//! Apply a residual interpolator and two separable height fields to a
//! completed cave cell. Only extrapolate the flat tails of a cubic spline;
//! the nonlinear interior is still evaluated by Minecraft.
use super::lerp;
use horizon_simd::Isa;

#[inline(always)]
fn minimum(a: f64, b: f64) -> f64 {
    if b < a || (a == b && b.is_sign_negative()) {
        b
    } else {
        a
    }
}

// ABI: 8 corners, 8 constants, then two groups of (8 Y, 16 XZ).
horizon_simd::kernel! {
    fn apply<'a, S: Simd>(_cpu: S, args: &'a [f64; 64], out: &'a mut [f64]) -> i32 {
        let height = out.len() / 16;
        for (row, dst) in out.chunks_exact_mut(4).enumerate() {
            let j = row / 4;
            let x = (row % 4) as f64 * 0.25;
            let y = (height - 1 - j) as f64 / height as f64;
            let (a,b) = super::plane(args, x, y);
            for (z, value) in dst.iter_mut().enumerate() {
                let k = row % 4 * 4 + z;
                let coord = (args[16+j] + args[24+k]) as f32;
                let spline = if coord < args[11] as f32 {
                    args[13]
                } else if coord > args[12] as f32 {
                    args[14]
                } else {
                    // Partial output is private scratch; caller discards it.
                    return -1;
                };
                let layer = minimum(args[8], lerp(z as f64 * 0.25, a, b));
                let density = *value + (layer + minimum(args[10], spline) * args[9]);
                *value = if density < args[15] { density }
                         else { minimum(density, args[40+j] + args[48+k]) };
            }
        }
        0
    }
}

/// # Safety
/// The input and scratch output must be disjoint, pinned for the duration
/// of this call and valid for the supplied number of doubles.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn horizon_surface_cell_v1(
    src: *const f64,
    inputs: i32,
    dst: *mut f64,
    count: i32,
) -> i32 {
    if inputs != 64 || !matches!(count, 64 | 128) || src.is_null() || dst.is_null() {
        return -1;
    }
    let (args, out) = unsafe {
        (
            &*src.cast::<[f64; 64]>(),
            std::slice::from_raw_parts_mut(dst, count as usize),
        )
    };
    if !args.iter().all(|v| v.abs() <= 1.0e50) || !out.iter().all(|v| v.is_finite()) {
        return -1;
    }
    apply(Isa::detect(), args, out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn signed_zero_matches_java_minimum() {
        for (a, b) in [(-0., 0.), (0., -0.), (-0., -0.)] {
            assert_eq!(minimum(a, b).to_bits(), (-0.0f64).to_bits());
        }
    }

    #[test]
    fn surface_rejects_unsupported_inputs() {
        let mut args = [0.; 64];
        let mut scratch = [0.; 128];
        // SAFETY: valid, separate buffers. The invalid input lengths tested
        // below are smaller than the allocations.
        let mut run = |args: &[f64; 64], inputs, count| unsafe {
            horizon_surface_cell_v1(args.as_ptr(), inputs, scratch.as_mut_ptr(), count)
        };
        assert_eq!(run(&args, 63, 128), -1);
        assert_eq!(run(&args, 64, 127), -1);
        args[11] = -1.;
        args[12] = 1.;
        assert_eq!(run(&args, 64, 64), -1); // interior
        args[16..24].fill(2.);
        assert_eq!(run(&args, 64, 128), 0);
        args[0] = f64::NAN;
        assert_eq!(run(&args, 64, 128), -1);
    }
}
