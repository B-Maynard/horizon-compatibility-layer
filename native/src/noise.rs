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
        self.evaluate::<false>(x, y, z, 0.)
    }

    #[inline(always)]
    fn evaluate<const SMEAR: bool>(&self, x: f64, y: f64, z: f64, smear: f64) -> f64 {
        let height = y * self.frequency;
        let (ix, x) = split(x * self.frequency, self.xo);
        let (iy, y) = split(height, self.yo);
        // ImprovedNoise uses the unmodified fractional height for fade,
        // but subtracts a quantized offset for the eight gradient dots.
        let ty = fade(y);
        let y = if SMEAR {
            let step = smear * self.frequency;
            let limit = if height >= 0. && height < y {
                height
            } else {
                y
            };
            y - (limit / step + 1.0e-7_f32 as f64).floor() * step
        } else {
            y
        };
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

// BlendedNoise uses a short control stack and two limit stacks. Unlike
// NormalNoise the frequencies descend by exact powers of two; the output
// of each octave is divided by its frequency before adding to the sum.
#[repr(C)]
struct Blend {
    xz_scale: f64,
    y_scale: f64,
    xz_factor: f64,
    y_factor: f64,
    smear: f64,
    main: [Octave; 8],
    low: [Octave; 16],
    high: [Octave; 16],
}

#[inline(always)]
fn stack(levels: &[Octave], x: f64, y: f64, z: f64, smear: f64) -> f64 {
    levels.iter().fold(0., |sum, o| {
        sum + o.evaluate::<true>(x, y, z, smear) * o.weight
    })
}

horizon_simd::kernel! {
    fn blend<'a, S: Simd>(_cpu: S, b: &'a Blend, x: f64, y: f64, z: f64) -> f64 {
        let (x, y, z) = (x * b.xz_scale, y * b.y_scale, z * b.xz_scale);
        let smear = b.y_scale * b.smear;
        let control = stack(&b.main, x / b.xz_factor, y / b.y_factor, z / b.xz_factor,
            smear / b.y_factor);
        let t = (control / 10. + 1.) / 2.;
        let a = if t >= 1. { 0. } else { stack(&b.low, x, y, z, smear) / 512. };
        let b = if t <= 0. { 0. } else { stack(&b.high, x, y, z, smear) / 512. };
        let value = if t < 0. { a } else if t > 1. { b } else { lerp(t, a, b) };
        value / 128.
    }
}

/// # Safety
/// Same alignment and lifetime as horizon_normal_v1; the pinned array
/// contains five scales followed by 8 + 16 + 16 packed octaves.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn horizon_blended_v1(
    src: *const f64,
    words: i32,
    x: f64,
    y: f64,
    z: f64,
) -> f64 {
    if src.is_null() || words != (size_of::<Blend>() / size_of::<f64>()) as i32 {
        return f64::NAN;
    }
    // SAFETY: repr(C) contains only f64 and raw permutation bytes.
    let data = unsafe { &*src.cast::<Blend>() };
    blend(horizon_simd::Isa::detect(), data, x, y, z)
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
    fn blended_layout_and_vertical_offset() {
        assert_eq!(size_of::<Blend>(), (5 + 40 * 38) * size_of::<f64>());
        let octave = Octave {
            frequency: 1.,
            amplitude: 1.,
            weight: 1.,
            xo: 0.,
            yo: 0.,
            zo: 0.,
            permutation: [0; 256],
        };
        // Every corner selects the x+y gradient. Quantization shifts the
        // gradient only; both samples still interpolate at fade(0.5).
        assert_eq!(octave.sample(0., 0.5, 0.), 0.);
        assert_eq!(octave.evaluate::<true>(0., 0.5, 0., 0.25), -0.5);
        assert_eq!(octave.evaluate::<true>(0., -0.5, 0., 0.25), -0.5);
        // Near the origin positive sample height caps the offset.
        let octave = Octave { yo: 0.5, ..octave };
        assert_eq!(octave.evaluate::<true>(0., 0., 0., 0.25), 0.);
    }

    #[test]
    fn invalid_bank_dimensions() {
        let data = [0.; 76];
        // SAFETY: test inputs are null or have sufficient backing storage.
        unsafe {
            assert!(horizon_normal_v1(std::ptr::null(), 76, 0., 0., 0.).is_nan());
            assert!(horizon_blended_v1(std::ptr::null(), 1525, 0., 0., 0.).is_nan());
            assert!(horizon_blended_v1(data.as_ptr(), 76, 0., 0., 0.).is_nan());
            for n in [-1, 0, 38, 75] {
                assert!(horizon_normal_v1(data.as_ptr(), n, 0., 0., 0.).is_nan());
            }
        }
    }
}
