package dev.falloutforecast.mc.client.render;

import org.lwjgl.opengl.GL20;
import org.lwjgl.system.MemoryStack;

import java.nio.FloatBuffer;
import java.util.HashMap;
import java.util.Map;

/** A GLSL 150 core program with cached uniform locations. */
public final class Shader {
    public final int id;
    private final Map<String, Integer> locs = new HashMap<>();

    public Shader(String name, String vert, String frag) {
        int vs = compile(name + ".vert", GL20.GL_VERTEX_SHADER, vert);
        int fs = compile(name + ".frag", GL20.GL_FRAGMENT_SHADER, frag);
        id = GL20.glCreateProgram();
        GL20.glAttachShader(id, vs);
        GL20.glAttachShader(id, fs);
        GL20.glBindAttribLocation(id, 0, "aPos");
        GL20.glBindAttribLocation(id, 1, "aNormal");
        GL20.glBindAttribLocation(id, 2, "aUv");
        GL20.glBindAttribLocation(id, 3, "aColor");
        GL20.glLinkProgram(id);
        if (GL20.glGetProgrami(id, GL20.GL_LINK_STATUS) == 0) {
            throw new IllegalStateException("Fallout Forecast shader " + name + " failed to link: " + GL20.glGetProgramInfoLog(id));
        }
        GL20.glDeleteShader(vs);
        GL20.glDeleteShader(fs);
    }

    private static int compile(String name, int type, String src) {
        int s = GL20.glCreateShader(type);
        GL20.glShaderSource(s, src);
        GL20.glCompileShader(s);
        if (GL20.glGetShaderi(s, GL20.GL_COMPILE_STATUS) == 0) {
            throw new IllegalStateException("Fallout Forecast shader " + name + " failed to compile: " + GL20.glGetShaderInfoLog(s));
        }
        return s;
    }

    public void use() {
        Gl.useProgram(id);
    }

    public int loc(String name) {
        return locs.computeIfAbsent(name, n -> GL20.glGetUniformLocation(id, n));
    }

    public void mat4(String name, float[] m) {
        int l = loc(name);
        if (l < 0) return;
        try (MemoryStack st = MemoryStack.stackPush()) {
            FloatBuffer fb = st.mallocFloat(16);
            fb.put(m).flip();
            GL20.glUniformMatrix4fv(l, false, fb);
        }
    }

    public void mat3(String name, float[] m) {
        int l = loc(name);
        if (l < 0) return;
        try (MemoryStack st = MemoryStack.stackPush()) {
            FloatBuffer fb = st.mallocFloat(9);
            fb.put(m).flip();
            GL20.glUniformMatrix3fv(l, false, fb);
        }
    }

    public void f(String name, double v) {
        int l = loc(name);
        if (l >= 0) GL20.glUniform1f(l, (float) v);
    }

    public void i(String name, int v) {
        int l = loc(name);
        if (l >= 0) GL20.glUniform1i(l, v);
    }

    public void v2(String name, double x, double y) {
        int l = loc(name);
        if (l >= 0) GL20.glUniform2f(l, (float) x, (float) y);
    }

    public void v3(String name, double x, double y, double z) {
        int l = loc(name);
        if (l >= 0) GL20.glUniform3f(l, (float) x, (float) y, (float) z);
    }

    public void v3(String name, float[] v) {
        v3(name, v[0], v[1], v[2]);
    }

    public void v4(String name, double x, double y, double z, double w) {
        int l = loc(name);
        if (l >= 0) GL20.glUniform4f(l, (float) x, (float) y, (float) z, (float) w);
    }

    public void v3array(String name, float[] data, int count) {
        int l = loc(name);
        if (l < 0 || count == 0) return;
        try (MemoryStack st = MemoryStack.stackPush()) {
            FloatBuffer fb = st.mallocFloat(count * 3);
            fb.put(data, 0, count * 3).flip();
            GL20.glUniform3fv(l, fb);
        }
    }

    public void farray(String name, float[] data, int count) {
        int l = loc(name);
        if (l < 0 || count == 0) return;
        try (MemoryStack st = MemoryStack.stackPush()) {
            FloatBuffer fb = st.mallocFloat(count);
            fb.put(data, 0, count).flip();
            GL20.glUniform1fv(l, fb);
        }
    }

    public void delete() {
        GL20.glDeleteProgram(id);
    }

    // =================================================================== sources

    public static final String WORLD_VERT = """
            #version 150
            in vec3 aPos;
            in vec3 aNormal;
            in vec2 aUv;
            in vec4 aColor;
            uniform mat4 uModel;
            uniform mat4 uView;
            uniform mat4 uProj;
            uniform mat3 uNormalMat;
            uniform float uSnap;
            uniform float uSnapMul;
            uniform vec2 uViewport;
            uniform float uWind;
            uniform float uWindTime;
            uniform float uFoliage;
            out vec3 vWorld;
            out vec3 vNormal;
            out vec2 vUv;
            out vec4 vColor;
            out float vViewDist;
            void main() {
                vec4 world = uModel * vec4(aPos, 1.0);
                if (uFoliage > 0.0 && uWind > 0.0) {
                    float bend = uWind * uFoliage * max(world.y, 0.0);
                    float phase = uWindTime * 2.8 + dot(world.xz, vec2(0.13, 0.09));
                    world.x += (sin(phase * 0.8) + 0.45) * bend * 0.045;
                    world.z += sin(phase) * bend * 0.026;
                }
                vWorld = world.xyz;
                vNormal = normalize(uNormalMat * aNormal);
                vUv = aUv;
                vColor = aColor;
                vec4 eye = uView * world;
                vViewDist = length(eye.xyz);
                vec4 clip = uProj * eye;
                // PS1 vertex snapping to a coarse clip-space grid (retro/ps1.gdshader)
                // Triplanar ("tri_*") surfaces never snap in the native game: they are the ground layers.
                if (uSnap * uSnapMul > 0.0 && clip.w > 0.0) {
                    vec2 grid = vec2(uSnap * uViewport.x / uViewport.y, uSnap);
                    clip.xy = floor(clip.xy / clip.w * grid + 0.5) / grid * clip.w;
                }
                gl_Position = clip;
            }
            """;

    public static final String WORLD_FRAG = """
            #version 150
            in vec3 vWorld;
            in vec3 vNormal;
            in vec2 vUv;
            in vec4 vColor;
            in float vViewDist;
            uniform sampler2D uTex;
            uniform int uUseTex;
            uniform int uUseVColor;
            uniform int uUnlit;
            uniform vec4 uBase;
            uniform vec3 uEmissive;
            uniform vec4 uTint;
            uniform vec3 uAmbient;
            uniform vec3 uSunDir;
            uniform vec3 uSunColor;
            uniform vec3 uFogColor;
            uniform float uFogBegin;
            uniform float uFogEnd;
            uniform float uFogMax;
            uniform float uAlphaCut;
            uniform float uWet;
            uniform float uFlash;
            uniform int uLightCount;
            uniform vec3 uLightPos[16];
            uniform vec3 uLightColor[16];
            uniform float uLightRange[16];
            uniform float uExposure;
            out vec4 fragColor;

            vec3 toLinear(vec3 c) { return pow(c, vec3(2.2)); }
            vec3 toSrgb(vec3 c) { return pow(max(c, vec3(0.0)), vec3(1.0 / 2.2)); }
            // Godot's filmic tonemap curve (approx.)
            vec3 filmic(vec3 x) {
                const float A = 0.22, B = 0.30, C = 0.10, D = 0.20, E = 0.01, F = 0.30;
                return ((x * (A * x + C * B) + D * E) / (x * (A * x + B) + D * F)) - E / F;
            }
            void main() {
                vec4 c = uBase;
                if (uUseVColor == 1) c *= vec4(toLinear(vColor.rgb), vColor.a);
                if (uUseTex == 1) {
                    vec4 t = texture(uTex, vUv);
                    c *= vec4(toLinear(t.rgb), t.a);
                }
                c *= uTint;
                if (c.a < uAlphaCut) discard;
                vec3 lit;
                if (uUnlit == 1) {
                    lit = c.rgb;
                } else {
                    vec3 n = normalize(vNormal);
                    if (!gl_FrontFacing) n = -n;
                    vec3 light = uAmbient;
                    light += uSunColor * max(dot(n, -uSunDir), 0.0);
                    for (int i = 0; i < 16; i++) {
                        if (i >= uLightCount) break;
                        vec3 d = uLightPos[i] - vWorld;
                        float dist = length(d);
                        float att = clamp(1.0 - dist / uLightRange[i], 0.0, 1.0);
                        att *= att;
                        light += uLightColor[i] * att * max(dot(n, d / max(dist, 0.001)), 0.0);
                    }
                    light += vec3(uFlash * 0.6);
                    lit = c.rgb * light * (1.0 - 0.42 * uWet);
                }
                lit += uEmissive;
                float fog = clamp((vViewDist - uFogBegin) / max(uFogEnd - uFogBegin, 0.001), 0.0, 1.0) * uFogMax;
                lit = mix(lit, uFogColor, fog);
                vec3 mapped = filmic(lit * uExposure * 2.0) / filmic(vec3(11.2));
                fragColor = vec4(toSrgb(mapped), c.a);
            }
            """;

    public static final String SKY_VERT = """
            #version 150
            in vec3 aPos;
            out vec2 vNdc;
            void main() {
                vNdc = aPos.xy;
                gl_Position = vec4(aPos.xy, 0.9999, 1.0);
            }
            """;

    public static final String SKY_FRAG = """
            #version 150
            in vec2 vNdc;
            uniform mat4 uInvViewProj;
            uniform vec3 uTop;
            uniform vec3 uHorizon;
            uniform vec3 uGround;
            uniform vec3 uGroundHorizon;
            uniform vec3 uFogColor;
            uniform float uFogAmount;
            uniform float uEnergy;
            uniform float uFlash;
            uniform float uCurve;
            uniform float uTime;
            uniform float uStorm;
            out vec4 fragColor;
            float hash(vec2 p) { return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453); }
            void main() {
                vec4 far = uInvViewProj * vec4(vNdc, 1.0, 1.0);
                vec3 dir = normalize(far.xyz / far.w);
                float h = dir.y;
                vec3 col;
                if (h >= 0.0) {
                    float t = pow(1.0 - h, 1.0 / max(uCurve * 10.0, 0.05));
                    col = mix(uTop, uHorizon, clamp(t, 0.0, 1.0));
                    // storm clouds
                    vec2 p = dir.xz / max(h + 0.15, 0.05) * 2.0 + vec2(uTime * 0.02, uTime * 0.01);
                    float n = hash(floor(p * 4.0)) * 0.5 + hash(floor(p * 9.0)) * 0.3;
                    col = mix(col, uFogColor * 0.8, uStorm * smoothstep(0.35, 0.9, n) * 0.6);
                } else {
                    col = mix(uGroundHorizon, uGround, clamp(-h * 4.0, 0.0, 1.0));
                }
                col *= uEnergy;
                col = mix(col, uFogColor, uFogAmount);
                col += vec3(0.85, 0.9, 1.0) * uFlash * 0.85;
                fragColor = vec4(col, 1.0);
            }
            """;

    /** Unlit, depth-tested colour geometry (rain, tracers, puddles, blasts, clouds). */
    public static final String FX_VERT = """
            #version 150
            in vec3 aPos;
            in vec3 aNormal;
            in vec2 aUv;
            in vec4 aColor;
            uniform mat4 uModel;
            uniform mat4 uView;
            uniform mat4 uProj;
            uniform float uRainTime;
            uniform vec3 uRainOrigin;
            uniform float uRainBox;
            uniform float uRainLen;
            uniform vec3 uRainWind;
            uniform int uRain;
            out vec4 vColor;
            out vec2 vUv;
            out float vViewDist;
            void main() {
                vec4 world;
                if (uRain == 1) {
                    // aPos = random point in a unit box, aUv.x = 0 top / 1 bottom of the streak
                    float fall = 18.0;
                    vec3 p = aPos * uRainBox;
                    p.y -= uRainTime * fall + aNormal.x * 100.0;
                    p = mod(p - uRainOrigin + vec3(uRainBox * 0.5), vec3(uRainBox)) + uRainOrigin - vec3(uRainBox * 0.5);
                    vec3 dir = normalize(vec3(uRainWind.x, -fall, uRainWind.z));
                    p += dir * aUv.x * uRainLen;
                    world = vec4(p, 1.0);
                } else {
                    world = uModel * vec4(aPos, 1.0);
                }
                vec4 eye = uView * world;
                vViewDist = length(eye.xyz);
                vColor = aColor;
                vUv = aUv;
                gl_Position = uProj * eye;
            }
            """;

    public static final String FX_FRAG = """
            #version 150
            in vec4 vColor;
            in vec2 vUv;
            in float vViewDist;
            uniform vec4 uColor;
            uniform vec3 uFogColor;
            uniform float uFogBegin;
            uniform float uFogEnd;
            uniform float uFogMax;
            uniform int uMode; // 0 flat, 1 radial fade (disc/blast), 2 soft sphere rim
            out vec4 fragColor;
            void main() {
                vec4 c = vColor * uColor;
                if (uMode == 1) {
                    float r = length(vUv * 2.0 - 1.0);
                    c.a *= smoothstep(1.0, 0.75, r);
                }
                float fog = clamp((vViewDist - uFogBegin) / max(uFogEnd - uFogBegin, 0.001), 0.0, 1.0) * uFogMax;
                c.rgb = mix(c.rgb, uFogColor, fog * 0.8);
                if (c.a <= 0.003) discard;
                fragColor = c;
            }
            """;

    public static final String POST_VERT = """
            #version 150
            in vec3 aPos;
            out vec2 vUv;
            void main() {
                vUv = aPos.xy * 0.5 + 0.5;
                gl_Position = vec4(aPos.xy, 0.0, 1.0);
            }
            """;

    /** Port of retro/retro_screen.gdshader (VHS composite). */
    public static final String POST_FRAG = """
            #version 150
            in vec2 vUv;
            uniform sampler2D uScreen;
            uniform vec2 uSize;
            uniform float uLines;
            uniform float uLevels;
            uniform float uDither;
            uniform float uBleed;
            uniform float uScanline;
            uniform float uVignette;
            uniform float uGlitch;
            uniform float uTime;
            uniform int uEnabled;
            uniform vec4 uOverlay;
            out vec4 fragColor;
            float hash(float n) { return fract(sin(n) * 43758.5453); }
            float bayer4(vec2 p) {
                int x = int(mod(p.x, 4.0));
                int y = int(mod(p.y, 4.0));
                int i = x + y * 4;
                float m[16] = float[16](0.0, 8.0, 2.0, 10.0, 12.0, 4.0, 14.0, 6.0, 3.0, 11.0, 1.0, 9.0, 15.0, 7.0, 13.0, 5.0);
                return m[i] / 16.0 - 0.5;
            }
            void main() {
                vec2 uv = vUv;
                if (uEnabled == 0) {
                    vec3 c0 = texture(uScreen, uv).rgb;
                    fragColor = vec4(mix(c0, uOverlay.rgb, uOverlay.a), 1.0);
                    return;
                }
                vec2 res = vec2(floor(uLines * uSize.x / uSize.y), uLines);
                float t = uTime;
                float row = floor((1.0 - uv.y) * res.y);
                float band = step(1.0 - uGlitch * 0.35, hash(floor((1.0 - uv.y) * 18.0) + floor(t * 12.0)));
                float wobble = sin((1.0 - uv.y) * 40.0 + t * 30.0) * 0.004 * uGlitch;
                uv.x += band * (hash(row + floor(t * 20.0)) - 0.5) * 0.06 * uGlitch + wobble;
                uv.x += (hash(row * 0.37 + floor(t * 60.0)) - 0.5) * 0.0015;
                vec2 cell = floor(uv * res);
                vec2 puv = (cell + 0.5) / res;
                vec2 px = vec2(uBleed / res.x, 0.0);
                vec3 col;
                col.r = texture(uScreen, puv + px).r;
                col.g = texture(uScreen, puv).g;
                col.b = texture(uScreen, puv - px).b;
                col += bayer4(cell) * uDither / uLevels;
                col = floor(col * uLevels + 0.5) / uLevels;
                col *= 1.0 - uScanline * step(0.5, fract((1.0 - uv.y) * res.y * 0.5));
                vec2 v = vUv - 0.5;
                col *= 1.0 - uVignette * dot(v, v) * 2.0;
                float bar = smoothstep(0.0, 0.02, abs(fract((1.0 - vUv.y) + t * 0.15) - 0.5) - 0.48);
                col = mix(col, vec3(0.9), (1.0 - bar) * 0.25 * uGlitch);
                col += (hash(cell.x * 13.1 + cell.y * 71.7 + floor(t * 30.0)) - 0.5) * 0.25 * uGlitch;
                col = mix(col, uOverlay.rgb, uOverlay.a);
                fragColor = vec4(col, 1.0);
            }
            """;
}
