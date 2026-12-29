#pragma once

#include <string>
#include <fstream>
#include <unordered_map>
#include <GLES2/gl2.h>

// The colour presets of the game menu (Vivid, Cinematic, ...), as one function of nine numbers a preset sets, so that every preset costs the same and none has a branch of its own.
// Everything is polynomial in half precision: no pow, no exp, one fract and a few multiplies. It is put in front of a shader only when a preset is on (a #define GRADED goes in first),
// so with the presets off the programs are the ones that were always used. See tools/malioc-check for the Mali work-register count of each program with it.
static constexpr const char *GRADE_GLSL = R"GLSL(
#ifdef GRADED
precision mediump float;
uniform mediump vec4 gradeA;     // black point, 1 / (white point - black point), contrast, saturation
uniform mediump vec4 gradeB;      // vibrance, lift of the shadows, vignette, depth of the scanlines
uniform mediump vec3 gradeTint;   // multiplies the colour
uniform mediump vec3 gradeShadow; // added in the darks
uniform mediump vec3 gradeLight;  // added in the lights
uniform highp float gradeRows;    // rows of the window, for the scanlines

mediump vec3 grade(mediump vec3 c, highp vec2 uv) {
    c = clamp((c - gradeA.x) * gradeA.y, 0.0, 1.0);
    mediump float y = dot(c, vec3(0.2126, 0.7152, 0.0722));
    mediump float chroma = max(c.r, max(c.g, c.b)) - min(c.r, min(c.g, c.b));
    c = y + (c - y) * (gradeA.w + gradeB.x * (1.0 - chroma));      // saturation, and vibrance that spares what is saturated already
    c = (c - 0.5) * gradeA.z + 0.5;
    c *= gradeTint;
    y = dot(c, vec3(0.2126, 0.7152, 0.0722));
    mediump float dark = 1.0 - y;
    c += gradeShadow * (dark * dark) + gradeLight * (y * y);
    mediump vec3 up = 1.0 - c;
    c += gradeB.y * (up * up);                                     // lifts the shadows most
    if (gradeB.z + gradeB.w > 0.0) {                               // the same for every pixel: the presets without these two skip them
        mediump vec2 p = uv * 2.0 - 1.0;
        c *= 1.0 - gradeB.z * dot(p, p);
        c *= 1.0 - gradeB.w * abs(fract(uv.y * gradeRows) - 0.5) * 2.0;
    }
    return clamp(c, 0.0, 1.0);
}
#endif
)GLSL";

// The source with the grade in it, or the source as it is.
inline std::string withGrade(const char *source, bool graded) {
    std::string text(source);
    if (!graded)
        return text;
    // after the #version line when there is one: that line must come first
    size_t first = text.find_first_not_of(" \t\r\n");
    size_t at = 0;
    if (first != std::string::npos && text.compare(first, 8, "#version") == 0)
        at = text.find('\n', first) + 1;
    text.insert(at, std::string("#define GRADED 1\n") + GRADE_GLSL);
    return text;
}

class Shader {
    protected:
        std::unordered_map<std::string, int> uniformLocations;
        std::unordered_map<std::string, int> attributeLocations;
        int programId;
        bool linked = false;
        GLuint bufferId;
        float quads[8] = {
            0.0f, 0.0f,
            0.0f, 1.0f,
            1.0f, 0.0f,
            1.0f, 1.0f
        };
        
    public:
        Shader(const char *vertexShader, const char *fragmentShader);
        virtual ~Shader();
        void use();
        void disable();
        void locateGrade();
        bool isValid() const { return linked; }
        int getUniformLoc(const std::string& name);
        int getAttributeLoc(const std::string& name);
};

class DrawableShader : public Shader {
    private:
        static constexpr const char *drawable_vert = R"GLSL(
            precision mediump float;
            uniform float xform[6];
            uniform vec2 viewSize;
            attribute vec2 position;
            varying vec2 vUV;

            vec2 applyXForm(vec2 p, float xform[6]) {
                return vec2(xform[0] * p.x + xform[2] * p.y + xform[4], xform[1] * p.x + xform[3] * p.y + xform[5]);
            }

            void main() {
                vUV = position;
                vec2 transformedPos = applyXForm(position, xform);
                gl_Position = vec4(2.0 * transformedPos.x / viewSize.x - 1.0, 1.0 - 2.0 * transformedPos.y / viewSize.y, 0.0, 1.0);
            }
        )GLSL";

        static constexpr const char *drawable_frag = R"GLSL(
            precision mediump float;

            uniform sampler2D texture;
#ifdef GRADED
            varying highp vec2 vUV;      // the scanlines need the position to a fraction of a row
#else
            varying vec2 vUV;
#endif
            uniform int is_cursor;
            uniform int swap_colors;

            void main() {
                vec4 color = vec4(0, 0, 0, 0);

                if (is_cursor == 0)
                    color = vec4(texture2D(texture, vUV).rgb, 1.0);
                else
                    color = texture2D(texture, vUV);

                if (swap_colors == 1)
                    color.rgba = color.bgra;
#ifdef GRADED
                if (is_cursor == 0)
                    color.rgb = grade(color.rgb, vUV);      // the pointer keeps its colours
#endif

                gl_FragColor = color;
            }
        )GLSL";

    public:
        DrawableShader(bool graded = false);
};

// The touch controls over the picture: a bitmap of premultiplied colour laid on the whole display.
class OverlayShader : public Shader {
    private:
        static constexpr const char *overlay_vert = R"GLSL(
            attribute vec2 position;
            varying vec2 vUV;

            void main() {
                vUV = position;
                gl_Position = vec4(2.0 * position.x - 1.0, 1.0 - 2.0 * position.y, 0.0, 1.0);
            }
        )GLSL";

        static constexpr const char *overlay_frag = R"GLSL(
            precision mediump float;
            uniform sampler2D texture;
            uniform vec4 stickThumb;
            uniform vec2 tileSize;
            varying vec2 vUV;

            void main() {
                vec4 color = texture2D(texture, vUV);
                if (stickThumb.w > 0.0) {
                    vec2 offset = (vUV - stickThumb.xy) * tileSize;
                    float coverage = 1.0 - smoothstep(stickThumb.z - 0.5, stickThumb.z + 0.5, length(offset));
                    float alpha = stickThumb.w * coverage;
                    color.rgb = vec3(alpha) + color.rgb * (1.0 - alpha);
                    color.a = alpha + color.a * (1.0 - alpha);
                }
                gl_FragColor = color;
            }
        )GLSL";

    public:
        OverlayShader();
};

// The sharp upscaler for the picture that is shown larger than it is (the X screen is shown scaled to the phone's display): Snapdragon Game Super Resolution 1, mobile variant
// (Copyright (c) 2025, Qualcomm Innovation Center, Inc., SPDX-License-Identifier: BSD-3-Clause, https://github.com/SnapdragonStudios/snapdragon-gsr), changed for this renderer:
// the picture is the window texture, drawn with the same quad and transform as DrawableShader, and the filter is skipped where the picture is not enlarged.
// Needs OpenGL ES 3.1 (textureGather); the renderer does not make it when the context is older. On Mali-G615 (malioc, Vulkan build of the same shader): 32 work registers, full occupancy.
class GsrShader : public Shader {
    private:
        static constexpr const char *gsr_vert = R"GLSL(#version 310 es
            precision highp float;
            uniform float xform[6];
            uniform vec2 viewSize;
            in vec2 position;
            out vec2 vUV;

            vec2 applyXForm(vec2 p, float xform[6]) {
                return vec2(xform[0] * p.x + xform[2] * p.y + xform[4], xform[1] * p.x + xform[3] * p.y + xform[5]);
            }

            void main() {
                vUV = position;
                vec2 transformedPos = applyXForm(position, xform);
                gl_Position = vec4(2.0 * transformedPos.x / viewSize.x - 1.0, 1.0 - 2.0 * transformedPos.y / viewSize.y, 0.0, 1.0);
            }
        )GLSL";

        static constexpr const char *gsr_frag = R"GLSL(#version 310 es
            precision mediump float;
            precision highp int;

            uniform highp vec4 ViewportInfo;      // 1/w, 1/h, w, h of the window texture
            uniform mediump sampler2D ps0;
            uniform int swap_colors;
            uniform float edgeSharpness;          // grows with the enlargement
            in highp vec2 vUV;
            out vec4 fragColor;

            const int mode = 1;                   // RGBA: the green channel stands for the luma
            const float edgeThreshold = 8.0 / 255.0;

            float fastLanczos2(float x) {
                float wA = x - 4.0;
                float wB = x * wA - wA;
                wA *= wA;
                return wB * wA;
            }

            vec2 weightY(float dx, float dy, float c, float std) {
                float x = ((dx * dx) + (dy * dy)) * 0.55 + clamp(abs(c) * std, 0.0, 1.0);
                float w = fastLanczos2(x);
                return vec2(w, w * c);
            }

            void main() {
                // texels of the window per pixel of the screen: 1 or more means the picture is not enlarged and nothing is filtered
                highp float texelsPerPixel = length(dFdx(vUV * ViewportInfo.zw));
                vec4 color;
                color.xyz = textureLod(ps0, vUV, 0.0).xyz;

                if (texelsPerPixel < 0.999) {
                    highp vec2 imgCoord = (vUV * ViewportInfo.zw) + vec2(-0.5, 0.5);
                    highp vec2 imgCoordPixel = floor(imgCoord);
                    highp vec2 coord = imgCoordPixel * ViewportInfo.xy;
                    vec2 pl = imgCoord + (-imgCoordPixel);
                    vec4 left = textureGather(ps0, coord, mode);

                    float edgeVote = abs(left.z - left.y) + abs(color[mode] - left.y) + abs(color[mode] - left.z);
                    if (edgeVote > edgeThreshold) {
                        coord.x += ViewportInfo.x;

                        vec4 right = textureGather(ps0, coord + vec2(ViewportInfo.x, 0.0), mode);
                        vec4 upDown;
                        upDown.xy = textureGather(ps0, coord + vec2(0.0, -ViewportInfo.y), mode).wz;
                        upDown.zw = textureGather(ps0, coord + vec2(0.0, ViewportInfo.y), mode).yx;

                        float mean = (left.y + left.z + right.x + right.w) * 0.25;
                        left = left - vec4(mean);
                        right = right - vec4(mean);
                        upDown = upDown - vec4(mean);
                        color.w = color[mode] - mean;

                        float sum = (((((abs(left.x) + abs(left.y)) + abs(left.z)) + abs(left.w)) + (((abs(right.x) + abs(right.y)) + abs(right.z)) + abs(right.w))) + (((abs(upDown.x) + abs(upDown.y)) + abs(upDown.z)) + abs(upDown.w)));
                        float std = 2.181818 / sum;

                        vec2 aWY = weightY(pl.x, pl.y + 1.0, upDown.x, std);
                        aWY += weightY(pl.x - 1.0, pl.y + 1.0, upDown.y, std);
                        aWY += weightY(pl.x - 1.0, pl.y - 2.0, upDown.z, std);
                        aWY += weightY(pl.x, pl.y - 2.0, upDown.w, std);
                        aWY += weightY(pl.x + 1.0, pl.y - 1.0, left.x, std);
                        aWY += weightY(pl.x, pl.y - 1.0, left.y, std);
                        aWY += weightY(pl.x, pl.y, left.z, std);
                        aWY += weightY(pl.x + 1.0, pl.y, left.w, std);
                        aWY += weightY(pl.x - 1.0, pl.y - 1.0, right.x, std);
                        aWY += weightY(pl.x - 2.0, pl.y - 1.0, right.y, std);
                        aWY += weightY(pl.x - 2.0, pl.y, right.z, std);
                        aWY += weightY(pl.x - 1.0, pl.y, right.w, std);

                        float finalY = aWY.y / aWY.x;

                        float maxY = max(max(left.y, left.z), max(right.x, right.w));
                        float minY = min(min(left.y, left.z), min(right.x, right.w));
                        finalY = clamp(edgeSharpness * finalY, minY, maxY);

                        float deltaY = finalY - color.w;

                        // smooth high contrast input
                        deltaY = clamp(deltaY, -23.0 / 255.0, 23.0 / 255.0);

                        color.x = clamp(color.x + deltaY, 0.0, 1.0);
                        color.y = clamp(color.y + deltaY, 0.0, 1.0);
                        color.z = clamp(color.z + deltaY, 0.0, 1.0);
                    }
                }

                color.w = 1.0;
                if (swap_colors == 1)
                    color.rgba = color.bgra;
#ifdef GRADED
                color.rgb = grade(color.rgb, vUV);
#endif

                fragColor = color;
            }
        )GLSL";

    public:
        GsrShader(bool graded = false);
};

// The sharp upscaler for the picture that is shown larger than it is: NVIDIA Image Scaling 1.0.3, SDR port (Copyright (c) 2022 NVIDIA CORPORATION & AFFILIATES, MIT,
// https://github.com/NVIDIAGameWorks/NVIDIAImageScaling), as a single fragment pass over the window texture. The 128 filter phases are read from a 256 x 1 RGBA32F
// texture (nis_coeff.hpp), so the program stays well inside the fragment uniform limits of OpenGL ES 3.0. Needs OpenGL ES 3.0.
class NisShader : public Shader {
    private:
        static constexpr const char *nis_vert = R"GLSL(#version 300 es
            precision highp float;
            uniform float xform[6];
            uniform vec2 viewSize;
            in vec2 position;
            out vec2 vUV;

            vec2 applyXForm(vec2 p, float xform[6]) {
                return vec2(xform[0] * p.x + xform[2] * p.y + xform[4], xform[1] * p.x + xform[3] * p.y + xform[5]);
            }

            void main() {
                vUV = position;
                vec2 transformedPos = applyXForm(position, xform);
                gl_Position = vec4(2.0 * transformedPos.x / viewSize.x - 1.0, 1.0 - 2.0 * transformedPos.y / viewSize.y, 0.0, 1.0);
            }
        )GLSL";

        static constexpr const char *nis_frag = R"GLSL(#version 300 es
            precision mediump float;
            precision highp int;

            uniform highp vec4 ViewportInfo;      // 1/w, 1/h, w, h of the window texture
            uniform mediump sampler2D ps0;
            uniform highp sampler2D coeffTex;     // 256 x 1 RGBA32F: the filter phases
            uniform int swap_colors;
            uniform float sharpness;              // 0..1
            in highp vec2 vUV;
            out vec4 fragColor;

            float patch[6][6];

            float tap(int k, int i) {
                vec4 v = texelFetch(coeffTex, ivec2(k * 2 + i / 4, 0), 0);
                int c = i % 4;
                if (c == 0) return v.x;
                if (c == 1) return v.y;
                if (c == 2) return v.z;
                return v.w;
            }

            vec3 sampleAt(highp vec2 q) {
                highp vec2 lo = vec2(0.5) * ViewportInfo.xy;
                q = clamp(q, lo, vec2(1.0) - lo);
                return textureLod(ps0, q, 0.0).rgb;
            }

            int phase(float t) {
                return clamp(int(t * 64.0), 0, 63);
            }

            vec4 edgeAt(int i, int j) {
                float a = patch[i - 1][j - 1], b = patch[i - 1][j], c = patch[i - 1][j + 1];
                float d = patch[i][j - 1], e = patch[i][j + 1];
                float g = patch[i + 1][j - 1], h = patch[i + 1][j], k = patch[i + 1][j + 1];
                vec4 grad = abs(vec4(a + b + c - g - h - k, a + d + g - c - e - k, d + a + b - h - k - e, d + g + h - b - c - e));
                vec2 hi = max(grad.xz, grad.yw);
                vec2 lo = min(grad.xz, grad.yw);
                bool axis = hi.x > max(max(lo.x * 2.201171875, lo.y), 0.0625);
                bool diag = hi.y > max(max(lo.y * 2.201171875, lo.x), 0.0625);
                vec2 weights = axis && diag ? hi / max(hi.x + hi.y, 0.000001) : vec2(1.0);
                return vec4(
                    axis && grad.x >= grad.y ? weights.x : 0.0,
                    axis && grad.y > grad.x ? weights.x : 0.0,
                    diag && grad.z >= grad.w ? weights.y : 0.0,
                    diag && grad.w > grad.z ? weights.y : 0.0
                );
            }

            float contrast3(float a, float b, float c) {
                return max(max(a, b), c) - min(min(a, b), c);
            }

            float poly(float p[6], float f) {
                int k = phase(f);
                float y = 0.0;
                float usm = 0.0;
                for (int i = 0; i < 6; i++) {
                    y += p[i] * tap(k, i);
                    usm += p[i] * tap(64 + k, i);
                }
                float a = contrast3(p[1], p[2], k <= 32 ? p[0] : p[3]);
                float b = contrast3(p[3], p[4], k <= 32 ? p[2] : p[5]);
                float lti = 1.0 - clamp((max(a, b) / (min(a, b) + 1.0 / 255.0) - 2.0) / 8.0, 0.0, 1.0);
                float t = sharpness / 1.5 - 0.5;
                float m = t * (t >= 0.0 ? 1.25 : 1.0);
                float n = t * (t >= 0.0 ? 1.25 : 1.75);
                float dark = 1.0 - clamp((y - 0.45) / 0.45, 0.0, 1.0);
                float gain = mix(max(0.0, 0.4 + m * 1.2), 1.6 + n * 1.8, dark);
                float limit = max(0.0, y) * mix(max(0.1, 0.14 + m * 0.32), 0.5 + m * 0.6, dark);
                return y + clamp(usm * gain, -limit, limit) * lti;
            }

            float diagonal(float fx, float fy, bool reverse) {
                // Mirroring Y turns the 135 degree filter into the 45 degree case.
                int sy = reverse ? -1 : 1;
                int row = reverse ? 5 : 0;
                float fyr = reverse ? 1.0 - fy : fy;
                float t = (fx - fyr) * 0.5;
                int signX = t >= 0.0 ? 1 : -1;
                float temp[7];
                for (int i = 1; i <= 4; i++) {
                    temp[2 * i - 2] = mix(patch[row + i * sy][i], patch[row + (i - signX) * sy][i + signX], abs(t));
                    if (i < 4)
                        temp[2 * i - 1] = mix(patch[row + (i + 1) * sy][i], patch[row + i * sy][i + 1], 0.5 + t);
                }
                float u = fx + fyr;
                float taps[6];
                int shift = u >= 1.0 ? 1 : 0;
                for (int i = 0; i < 6; i++)
                    taps[i] = temp[i + shift];
                return poly(taps, fract(u));
            }

            void main() {
                highp vec2 size = ViewportInfo.zw;
                highp vec2 pos = vUV * size - 0.5;
                highp vec2 f = fract(pos);
                const vec3 luma = vec3(0.2126, 0.7152, 0.0722);
                int kx = phase(f.x);
                int ky = phase(f.y);
                float base = 0.0;
                for (int i = 0; i < 6; i++) {
                    for (int j = 0; j < 6; j++) {
                        highp vec2 q = (floor(pos) + vec2(float(j), float(i)) - 1.5) * ViewportInfo.xy;
                        float y = dot(sampleAt(q), luma);
                        patch[i][j] = y;
                        base += y * tap(kx, j) * tap(ky, i);
                    }
                }
                vec4 w = mix(mix(edgeAt(2, 2), edgeAt(2, 3), f.x), mix(edgeAt(3, 2), edgeAt(3, 3), f.x), f.y);
                float result = base * (1.0 - dot(w, vec4(1.0)));
                float taps[6];
                if (w.x > 0.0) {
                    for (int i = 0; i < 6; i++)
                        taps[i] = mix(patch[i][2], patch[i][3], f.x);
                    result += w.x * poly(taps, f.y);
                }
                if (w.y > 0.0) {
                    for (int i = 0; i < 6; i++)
                        taps[i] = mix(patch[2][i], patch[3][i], f.y);
                    result += w.y * poly(taps, f.x);
                }
                if (w.z > 0.0)
                    result += w.z * diagonal(f.x, f.y, false);
                if (w.w > 0.0)
                    result += w.w * diagonal(f.x, f.y, true);
                vec3 rgb = sampleAt(vUV);
                vec3 color = clamp(rgb + (result - dot(rgb, luma)), 0.0, 1.0);

                vec4 outColor = vec4(color, 1.0);
                if (swap_colors == 1)
                    outColor.rgba = outColor.bgra;
#ifdef GRADED
                outColor.rgb = grade(outColor.rgb, vUV);
#endif
                fragColor = outColor;
            }
        )GLSL";

    public:
        NisShader(bool graded = false);
        ~NisShader() override;
        GLuint coefficientTexture() const { return coeffTexture; }
    private:
        GLuint coeffTexture = 0;
};

// The light sharpening for what is shown about as large as it is: AMD FidelityFX Super Resolution 1 RCAS (Copyright (c) 2021 Advanced Micro Devices, Inc., MIT), in the five tap
// form of WinlatorMali's post processing (MIT). OpenGL ES 3.0. On Mali-G615 (malioc): 31 work registers.
class RcasShader : public Shader {
    private:
        static constexpr const char *rcas_vert = R"GLSL(#version 300 es
            precision highp float;
            uniform float xform[6];
            uniform vec2 viewSize;
            in vec2 position;
            out vec2 vUV;

            vec2 applyXForm(vec2 p, float xform[6]) {
                return vec2(xform[0] * p.x + xform[2] * p.y + xform[4], xform[1] * p.x + xform[3] * p.y + xform[5]);
            }

            void main() {
                vUV = position;
                vec2 transformedPos = applyXForm(position, xform);
                gl_Position = vec4(2.0 * transformedPos.x / viewSize.x - 1.0, 1.0 - 2.0 * transformedPos.y / viewSize.y, 0.0, 1.0);
            }
        )GLSL";

        static constexpr const char *rcas_frag = R"GLSL(#version 300 es
            precision mediump float;

            uniform mediump sampler2D ps0;
            uniform highp vec2 texelSize;
            uniform int swap_colors;
            in highp vec2 vUV;
            out vec4 fragColor;

            void main() {
                vec3 b = texture(ps0, vUV + vec2(0.0, -texelSize.y)).rgb;
                vec3 d = texture(ps0, vUV + vec2(-texelSize.x, 0.0)).rgb;
                vec3 e = texture(ps0, vUV).rgb;
                vec3 f = texture(ps0, vUV + vec2(texelSize.x, 0.0)).rgb;
                vec3 h = texture(ps0, vUV + vec2(0.0, texelSize.y)).rgb;

                float bL = b.b * 0.5 + (b.r * 0.5 + b.g);
                float dL = d.b * 0.5 + (d.r * 0.5 + d.g);
                float eL = e.b * 0.5 + (e.r * 0.5 + e.g);
                float fL = f.b * 0.5 + (f.r * 0.5 + f.g);
                float hL = h.b * 0.5 + (h.r * 0.5 + h.g);
                float nz = 0.25 * bL + 0.25 * dL + 0.25 * fL + 0.25 * hL - eL;
                float mxL = max(max(max(bL, dL), max(fL, hL)), eL);
                float mnL = min(min(min(bL, dL), min(fL, hL)), eL);
                nz = clamp(abs(nz) / max(mxL - mnL, 0.0001), 0.0, 1.0);
                nz = -0.5 * nz + 1.0;                 // less sharpening where the neighbourhood is noise

                vec3 mn4 = min(min(b, d), min(f, h));
                vec3 mx4 = max(max(b, d), max(f, h));
                vec3 hitMin = mn4 / (4.0 * max(mx4, vec3(0.0001)));
                vec3 hitMax = (vec3(1.0) - mx4) / (4.0 * max(vec3(1.0) - mn4, vec3(0.0001)));
                vec3 lobe = max(-min(hitMin, hitMax), vec3(-0.1875));
                vec3 w = lobe * (0.5 * nz);             // 0.5: one stop below RCAS's strongest
                vec3 color = clamp(((b + d + f + h) * w + e) / (vec3(1.0) + 4.0 * w), 0.0, 1.0);

                vec4 result = vec4(color, 1.0);
                if (swap_colors == 1)
                    result.rgba = result.bgra;
#ifdef GRADED
                result.rgb = grade(result.rgb, vUV);
#endif

                fragColor = result;
            }
        )GLSL";

    public:
        RcasShader(bool graded = false);
};
