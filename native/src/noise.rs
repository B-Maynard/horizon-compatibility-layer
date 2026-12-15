//! Immutable double-precision NormalNoise. One call covers both Perlin
//! stacks. Do not fold octave factors into inputs or fuse mul-adds: even a
//! one-bit difference can flip the sign of a density or a range condition.
use super::lerp;

#[repr(C)]
struct Octave {
    frequency: f64,
    amplitude: f64,
    weight: f64,
    xo: f64,
    yo: f64,
    zo: f64,
    permutation: [u8; 256],
}

const GRAD: [[f64; 3]; 16] = [
    [1., 1., 0.],
    [-1., 1., 0.],
    [1., -1., 0.],
    [-1., -1., 0.],
    [1., 0., 1.],
    [-1., 0., 1.],
    [1., 0., -1.],
    [-1., 0., -1.],
    [0., 1., 1.],
    [0., -1., 1.],
    [0., 1., -1.],
    [0., -1., -1.],
    [1., 1., 0.],
    [0., -1., 1.],
    [-1., 1., 0.],
    [0., -1., -1.],
];

#[inline(always)]
fn fade(t: f64) -> f64 {
    t * t * t * (t * (t * 6. - 15.) + 10.)
}

#[inline(always)]
fn split(mut p: f64, origin: f64) -> (usize, f64) {
    const PERIOD: f64 = 33554432.;
    // Preserve the rounding of (p/period + 0.5) immediately below the
    // half-period, where Java can round up to the next lattice.
    if p.abs() >= PERIOD / 4. {
        p -= PERIOD * (p / PERIOD + 0.5).floor();
    }
    let t = p + origin;
    let i = t.floor();
    // Permutation indexing only consumes the low eight bits. For a
    // wrapped integer the biased double has exactly unit spacing, so its
    // low bits equal the two's-complement index even at negative positions.
    ((i + 6755399441055744.).to_bits() as usize, t - i)
}

impl Octave {
    #[inline(always)]
    fn sample(&self, x: f64, y: f64, z: f64) -> f64 {
        let (ix, x) = split(x * self.frequency, self.xo);
        let (iy, y) = split(y * self.frequency, self.yo);
        let (iz, z) = split(z * self.frequency, self.zo);
        let p = |i: usize| self.permutation[i & 255] as usize;
        let a = p(ix).wrapping_add(iy);
        let b = p(ix.wrapping_add(1)).wrapping_add(iy);
        let pair = |i: usize, x: f64, y: f64| {
            let base = p(i).wrapping_add(iz);
            let dot = |n: usize, z: f64| {
                let g = GRAD[p(n) & 15];
                g[0] * x + g[1] * y + g[2] * z
            };
            [dot(base, z), dot(base.wrapping_add(1), z - 1.)]
        };
        let l = pair(a, x, y);
        let r = pair(b, x - 1., y);
        let u = pair(a.wrapping_add(1), x, y - 1.);
        let v = pair(b.wrapping_add(1), x - 1., y - 1.);
        let tx = fade(x);
        let ty = fade(y);
        let plane = |i: usize| lerp(ty, lerp(tx, l[i], r[i]), lerp(tx, u[i], v[i]));
        lerp(fade(z), plane(0), plane(1))
    }
}

#[inline(always)]
fn normal(levels: &[Octave], x: f64, y: f64, z: f64) -> f64 {
    const SECOND: f64 = 1.0181268882175227;
    let bank = |slice: &[Octave], x, y, z| {
        slice
            .iter()
            .fold(0., |s, o| s + o.amplitude * o.sample(x, y, z) * o.weight)
    };
    let (a, b) = levels.split_at(levels.len() / 2);
    bank(a, x, y, z) + bank(b, x * SECOND, y * SECOND, z * SECOND)
}

horizon_simd::kernel! {
    fn sample<'a, S: Simd>(_cpu: S, levels: &'a [Octave], x: f64, y: f64, z: f64) -> f64 {
        normal(levels, x, y, z)
    }
}

/// # Safety
/// The Java caller passes a pinned, double-aligned array of exactly
/// `words` doubles. Each stack holds the same number of nonzero octaves.
/// No pointers are retained across calls.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn horizon_normal_v1(
    src: *const f64,
    words: i32,
    x: f64,
    y: f64,
    z: f64,
) -> f64 {
    const WORDS: i32 = (size_of::<Octave>() / size_of::<f64>()) as i32;
    if src.is_null() || !(2 * WORDS..=64 * WORDS).contains(&words) || words % (2 * WORDS) != 0 {
        return f64::NAN;
    }
    // SAFETY: repr(C) consists of six doubles followed by the 256 raw
    // permutation bytes. All bit patterns are legal for these fields.
    let levels = unsafe { std::slice::from_raw_parts(src.cast(), (words / WORDS) as usize) };
    sample(horizon_simd::Isa::detect(), levels, x, y, z)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn negative_and_wrapped_permutation_indices() {
        const PERIOD: f64 = 33554432.;
        let edge = (PERIOD / 2.).next_down();
        let reference = edge - PERIOD * (edge / PERIOD + 0.5).floor();
        assert_eq!(split(edge, 0.).1, reference - reference.floor());
        for i in [-256, -1, 0, 1, 256, 65535] {
            for frac in [-0.5, 0., 0.375, 0.5] {
                let p = (i as f64 + frac) * PERIOD;
                for origin in [0., 0.625, 255.125] {
                    let t = p - PERIOD * (p / PERIOD + 0.5).floor() + origin;
                    let (index, offset) = split(p, origin);
                    assert_eq!(index & 255, (t.floor() as i32 & 255) as usize);
                    assert_eq!(offset, t - t.floor());
                }
            }
        }
    }

    #[test]
    fn invalid_bank_dimensions() {
        let data = [0.; 76];
        // SAFETY: test inputs are null or have sufficient backing storage.
        unsafe {
            assert!(horizon_normal_v1(std::ptr::null(), 76, 0., 0., 0.).is_nan());
            for n in [-1, 0, 38, 75] {
                assert!(horizon_normal_v1(data.as_ptr(), n, 0., 0., 0.).is_nan());
            }
        }
    }
}
