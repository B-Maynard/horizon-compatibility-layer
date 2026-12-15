//! Batched 26.1.2 final-density operation. The five coarse lattices come from
//! the running server (including its mods). Horizon dispatches a whole cell;
//! keep the arithmetic in doubles, NOT the 26.3 generator's f32 format.
mod noise;
mod surface;
use horizon_simd::Isa;

const INPUTS: usize = 51;

#[inline(always)]
fn lerp(t: f64, a: f64, b: f64) -> f64 {
    a + t * (b - a)
}

#[inline(always)]
fn plane(c: &[f64], x: f64, y: f64) -> (f64, f64) {
    (
        lerp(y, lerp(x, c[0], c[1]), lerp(x, c[2], c[3])),
        lerp(y, lerp(x, c[4], c[5]), lerp(x, c[6], c[7])),
    )
}

// Input ABI v1: five 8-corner lattices (x fastest), then the 11 parameters
// extracted by CavePlan. Return the last index visited by the MIN right
// operand, or the length if Java's fillAllDirectly was the last traversal.
horizon_simd::kernel! {
    fn fill<'a, S: Simd>(_cpu: S, input: &'a [f64; INPUTS], out: &'a mut [f64]) -> i32 {
        let [scale, lo, hi, inside, amplitude, ridge_max, cave_min, adjust, bias, gain, offset] =
            input.last_chunk::<11>().copied().unwrap();
        let height = out.len() / 16;
        let mut last = out.len();
        for (row, dst) in out.chunks_exact_mut(4).enumerate() {
            let x = (row % 4) as f64 * 0.25;
            let y = (height - 1 - row / 4) as f64 / height as f64;
            let terrain = plane(input, x, y);
            let toggle = plane(&input[8..], x, y);
            let thickness = plane(&input[16..], x, y);
            let a = plane(&input[24..], x, y);
            let b = plane(&input[32..], x, y);
            for (z, value) in dst.iter_mut().enumerate() {
                let t = z as f64 * 0.25;
                let d = (lerp(t, terrain.0, terrain.1) * scale).clamp(-1., 1.);
                let left = d / 2. - d * d * d / 24.;
                if left < cave_min {
                    *value = left;
                    continue;
                }
                last = row * 4 + z;
                let gate = lerp(t, toggle.0, toggle.1);
                let mut right = if gate >= lo && gate < hi {
                    inside
                } else {
                    let first = lerp(t, a.0, a.1).abs();
                    let ridge = if first > ridge_max {
                        first
                    } else {
                        first.max(lerp(t, b.0, b.1).abs())
                    };
                    lerp(t, thickness.0, thickness.1) + ridge * amplitude
                };
                if adjust != 0. {
                    right = (right + bias) * gain + offset;
                }
                // Math.min prefers -0.0 in either order.
                *value = if right < left || (right == left && right.is_sign_negative()) {
                    right
                } else {
                    left
                };
            }
        }
        last as i32
    }
}

/// # Safety
/// Java passes two distinct pinned double arrays valid for the call only.
/// No heap pointer is retained, and no JVM calls occur inside this kernel.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn horizon_cave_cell_v1(
    src: *const f64,
    inputs: i32,
    dst: *mut f64,
    count: i32,
) -> i32 {
    if inputs != INPUTS as i32 || !matches!(count, 64 | 128) || src.is_null() || dst.is_null() {
        return -1;
    }
    // SAFETY: lengths checked above; arrays are borrowed per the FFM contract.
    let (input, out) = unsafe {
        (
            &*src.cast::<[f64; INPUTS]>(),
            std::slice::from_raw_parts_mut(dst, count as usize),
        )
    };
    // Reject non-finite or extreme inputs before any intermediate can overflow.
    if !input.iter().all(|v| v.abs() <= 1.0e50) {
        return -1;
    }
    fill(Isa::detect(), input, out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn dispatch_matches_on_each_supported_cpu_path() {
        let mut inputs = [0.; INPUTS];
        inputs[40..].copy_from_slice(&[
            0.64,
            -1e6,
            0.,
            64.,
            1.5,
            4.333333333333333,
            -0.15833333333333333,
            1.,
            -0.2,
            1.,
            0.2,
        ]);
        for size in [64, 128] {
            let mut reference = vec![0.; size];
            let mut result = vec![0.; size];
            for phase in 1..=64 {
                for (i, x) in inputs[..40].iter_mut().enumerate() {
                    *x = ((phase * 13 + i * 17) as f64).sin();
                }
                let cursor = fill(Isa::Scalar, &inputs, &mut reference);
                for isa in Isa::supported_list() {
                    assert_eq!(fill(isa, &inputs, &mut result), cursor);
                    for (a, b) in reference.iter().zip(&result) {
                        assert_eq!(a.to_bits(), b.to_bits(), "{isa:?}");
                    }
                }
            }
        }
    }

    #[test]
    fn all_skipped_and_partially_visited_cells_leave_the_java_cursor() {
        let mut inputs = [0.; INPUTS];
        inputs[40] = 1.;
        inputs[46] = 0.;
        inputs[..8].fill(-1.);
        let mut out = [0.; 64];
        assert_eq!(fill(Isa::Scalar, &inputs, &mut out), 64);
        // Top half visits the right operand. At y = 0.5 the left side
        // equals the bound, so the right operand must still be visited.
        inputs[2..4].fill(1.);
        inputs[6..8].fill(1.);
        assert_eq!(fill(Isa::Scalar, &inputs, &mut out), 31);
        assert_eq!(out[31].to_bits(), 0);
        assert!(out[32] < 0.);
    }
}
