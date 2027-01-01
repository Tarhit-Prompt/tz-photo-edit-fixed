use jni::objects::{JByteArray, JClass};
use jni::sys::{jdouble, jint, jstring};
use jni::JNIEnv;
use vtracer::{ColorImage, Config, Preset};

/// JNI entry point matching:
/// `com.tzerone.tzphotoedit.engine.vector.VTracerNative.nativeTraceRgbaToSvg`
///
/// Preset mapping:
///   0 -> Preset::Bw
///   1 -> Preset::Poster
///   2 -> Preset::Photo
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_tzerone_tzphotoedit_engine_vector_VTracerNative_nativeTraceRgbaToSvg<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    rgba_bytes: JByteArray<'local>,
    width: jint,
    height: jint,
    preset: jint,
    filter_speckle: jint,
    color_precision: jint,
    layer_difference: jint,
    corner_threshold: jint,
    simplify_tolerance: jdouble,
) -> jstring {
    let result = (|| -> Result<String, String> {
        if width <= 0 || height <= 0 {
            return Err("Invalid image dimensions for VTracer".to_string());
        }
        let w = width as usize;
        let h = height as usize;
        let expected_len = w
            .checked_mul(h)
            .and_then(|px| px.checked_mul(4))
            .ok_or_else(|| "Image dimensions overflow buffer size".to_string())?;

        let pixels_signed = env
            .convert_byte_array(&rgba_bytes)
            .map_err(|e| format!("Failed to read RGBA byte array: {e}"))?;

        if pixels_signed.len() != expected_len {
            return Err(format!(
                "RGBA buffer size mismatch: got {}, expected {}",
                pixels_signed.len(),
                expected_len
            ));
        }

        // Convert Vec<i8> -> Vec<u8> safely without extra allocation
        let pixels: Vec<u8> = {
            let mut v = std::mem::ManuallyDrop::new(pixels_signed);
            // SAFETY: i8 and u8 have identical size and alignment (1 byte).
            unsafe { Vec::from_raw_parts(v.as_mut_ptr() as *mut u8, v.len(), v.capacity()) }
        };

        let preset_enum = match preset {
            0 => Preset::Bw,
            2 => Preset::Photo,
            _ => Preset::Poster,
        };

        let mut cfg = Config::from_preset(preset_enum);
        cfg.filter_speckle = filter_speckle.max(0) as usize;
        cfg.color_precision = color_precision.clamp(1, 8);
        cfg.layer_difference = layer_difference.clamp(0, 255);
        cfg.corner_threshold = corner_threshold.clamp(0, 180);
        cfg.simplify = if simplify_tolerance > 0.0 {
            Some(simplify_tolerance)
        } else {
            None
        };

        let img = ColorImage {
            pixels,
            width: w,
            height: h,
        };

        let pipeline = cfg.build().map_err(|e| e.to_string())?;
        pipeline.to_svg(&img).map_err(|e| e.to_string())
    })();

    match result {
        Ok(svg) => match env.new_string(svg) {
            Ok(js) => js.into_raw(),
            Err(e) => {
                let _ = env.throw_new("java/lang/RuntimeException", format!("JNI string error: {e}"));
                std::ptr::null_mut()
            }
        },
        Err(msg) => {
            let _ = env.throw_new("java/lang/RuntimeException", msg);
            std::ptr::null_mut()
        }
    }
}
