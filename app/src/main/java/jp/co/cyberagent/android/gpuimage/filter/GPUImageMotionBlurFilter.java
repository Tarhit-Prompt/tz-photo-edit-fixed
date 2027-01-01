package jp.co.cyberagent.android.gpuimage.filter;

import android.opengl.GLES20;

public class GPUImageMotionBlurFilter extends GPUImageFilter {
    public static final String MOTION_BLUR_FRAGMENT_SHADER = "" +
            "precision highp float;\n" +
            "varying highp vec2 textureCoordinate;\n" +
            "\n" +
            "uniform sampler2D inputImageTexture;\n" +
            "\n" +
            "uniform highp vec2 texelStep;\n" +
            "\n" +
            "highp vec3 toLinear(highp vec3 c) {\n" +
            "    highp vec3 lo = c / 12.92;\n" +
            "    highp vec3 hi = pow((c + 0.055) / 1.055, vec3(2.4));\n" +
            "    return mix(lo, hi, step(vec3(0.04045), c));\n" +
            "}\n" +
            "highp vec3 toSrgb(highp vec3 c) {\n" +
            "    c = clamp(c, 0.0, 1.0);\n" +
            "    highp vec3 lo = c * 12.92;\n" +
            "    highp vec3 hi = 1.055 * pow(max(c, vec3(1e-6)), vec3(1.0 / 2.4)) - 0.055;\n" +
            "    return mix(lo, hi, step(vec3(0.0031308), c));\n" +
            "}\n" +
            "void main()\n" +
            "{\n" +
            "    highp vec4 accum = vec4(0.0);\n" +
            "    highp float wSum = 0.0;\n" +
            "    highp float jitter = fract(sin(mod(dot(textureCoordinate * 1024.0, vec2(12.9898, 78.233)), 6.2831853)) * 43758.5453) - 0.5;\n" +
            "    for (int i = -10; i <= 10; i++) {\n" +
            "        highp float fi = (float(i) + jitter * 0.45) / 10.0;\n" +
            "        highp float w = exp(-1.55 * fi * fi);\n" +
            "        highp vec2 uv = clamp(textureCoordinate + texelStep * fi, 0.0, 1.0);\n" +
            "        highp vec4 s = texture2D(inputImageTexture, uv);\n" +
            "        if (s.a > 0.001) {\n" +
            "            highp vec3 straight = clamp(s.rgb / s.a, 0.0, 1.0);\n" +
            "            accum += vec4(toLinear(straight) * s.a, s.a) * w;\n" +
            "        }\n" +
            "        wSum += w;\n" +
            "    }\n" +
            "    highp vec4 norm = accum / max(wSum, 0.0001);\n" +
            "    highp float outA = clamp(norm.a, 0.0, 1.0);\n" +
            "    highp vec3 outRgb = (outA > 0.0005) ? toSrgb(norm.rgb / outA) : vec3(0.0);\n" +
            "    gl_FragColor = vec4(outRgb * outA, outA);\n" +
            "}\n";

    private float texelStepX;
    private float texelStepY;
    private int texelStepLocation = -1;

    public GPUImageMotionBlurFilter() {
        this(0f, 0f);
    }

    public GPUImageMotionBlurFilter(float texelStepX, float texelStepY) {
        super(NO_FILTER_VERTEX_SHADER, MOTION_BLUR_FRAGMENT_SHADER);
        this.texelStepX = texelStepX;
        this.texelStepY = texelStepY;
    }

    @Override
    public void onInit() {
        super.onInit();
        texelStepLocation = GLES20.glGetUniformLocation(getProgram(), "texelStep");
    }

    @Override
    public void onInitialized() {
        super.onInitialized();
        setTexelStep(texelStepX, texelStepY);
    }

    public void setTexelStep(final float stepX, final float stepY) {
        this.texelStepX = stepX;
        this.texelStepY = stepY;
        if (isInitialized() && texelStepLocation >= 0) {
            setFloatVec2(texelStepLocation, new float[]{stepX, stepY});
        }
    }
}
