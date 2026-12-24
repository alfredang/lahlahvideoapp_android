package sg.com.tertiarycourses.lahlahvideo.render

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30.*
import android.opengl.GLUtils
import android.view.Surface
import sg.com.tertiarycourses.lahlahvideo.core.LahLahException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One OpenGL context on the current thread. */
class Egl {
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val config: EGLConfig
    private val context: EGLContext
    private val idle: EGLSurface

    init {
        val v = IntArray(2)
        if (!EGL14.eglInitialize(display, v, 0, v, 1)) throw LahLahException("Could not start the video engine.")
        val configs = arrayOfNulls<EGLConfig>(1)
        val attrs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            0x3142 /* EGL_RECORDABLE_ANDROID */, 1, EGL14.EGL_NONE,
        )
        if (!EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, v, 0) || configs[0] == null) throw LahLahException("This phone's graphics cannot draw video.")
        config = configs[0]!!
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        idle = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        current()
    }

    fun window(s: Surface): EGLSurface = EGL14.eglCreateWindowSurface(display, config, s, intArrayOf(EGL14.EGL_NONE), 0)
    fun current(s: EGLSurface = idle) = EGL14.eglMakeCurrent(display, s, s, context)
    fun swap(s: EGLSurface, nanos: Long? = null): Boolean {
        if (nanos != null) EGLExt.eglPresentationTimeANDROID(display, s, nanos)
        return EGL14.eglSwapBuffers(display, s)
    }
    fun size(s: EGLSurface): Pair<Int, Int> {
        val v = IntArray(2)
        EGL14.eglQuerySurface(display, s, EGL14.EGL_WIDTH, v, 0); EGL14.eglQuerySurface(display, s, EGL14.EGL_HEIGHT, v, 1)
        return v[0] to v[1]
    }
    fun destroy(s: EGLSurface) { current(); EGL14.eglDestroySurface(display, s) }
    fun release() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, idle)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
    }
}

/** A picture on the graphics chip. Everything here keeps the top row at v = 0. */
open class Tex(val id: Int, val w: Int, val h: Int) {
    open fun free() = glDeleteTextures(1, intArrayOf(id), 0)

    companion object {
        fun make(target: Int = GL_TEXTURE_2D, min: Int = GL_LINEAR): Int {
            val t = IntArray(1)
            glGenTextures(1, t, 0)
            glBindTexture(target, t[0])
            glTexParameteri(target, GL_TEXTURE_MIN_FILTER, min)
            glTexParameteri(target, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
            glTexParameteri(target, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
            glTexParameteri(target, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
            return t[0]
        }
        fun external() = make(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        fun of(b: Bitmap): Tex {
            val id = make(min = GL_LINEAR_MIPMAP_LINEAR)
            GLUtils.texImage2D(GL_TEXTURE_2D, 0, b, 0)
            glGenerateMipmap(GL_TEXTURE_2D)
            return Tex(id, b.width, b.height)
        }
    }
}

/** A picture that can be drawn into. */
class Canvas(w: Int, h: Int) : Tex(make(), w, h) {
    private val fbo = IntArray(1)

    init {
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, null)
        glGenFramebuffers(1, fbo, 0)
        bind()
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, id, 0)
        if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) throw LahLahException("This phone cannot draw at this size.")
    }

    fun bind() { glBindFramebuffer(GL_FRAMEBUFFER, fbo[0]); glViewport(0, 0, w, h) }
    fun clear(color: Int) {
        bind()
        glClearColor((color shr 16 and 255) / 255f, (color shr 8 and 255) / 255f, (color and 255) / 255f, 1f)
        glClear(GL_COLOR_BUFFER_BIT)
    }
    fun read(): Bitmap {
        bind()
        val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        glPixelStorei(GL_PACK_ALIGNMENT, 1)
        glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, buf)
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(buf) }
    }
    override fun free() { glDeleteFramebuffers(1, fbo, 0); super.free() }
}

class Program(fragment: String) {
    private val id = glCreateProgram()
    private val places = HashMap<String, Int>()

    init {
        for ((type, src) in listOf(GL_VERTEX_SHADER to VERTEX, GL_FRAGMENT_SHADER to fragment)) {
            val s = glCreateShader(type)
            glShaderSource(s, src); glCompileShader(s)
            val ok = IntArray(1)
            glGetShaderiv(s, GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) throw LahLahException("Video engine: ${glGetShaderInfoLog(s)}")
            glAttachShader(id, s); glDeleteShader(s)
        }
        glBindAttribLocation(id, 0, "aPos")
        glLinkProgram(id)
    }

    private fun at(n: String) = places.getOrPut(n) { glGetUniformLocation(id, n) }
    fun use() = apply { glUseProgram(id) }
    fun free() = glDeleteProgram(id)
    fun set(n: String, vararg v: Float) = apply {
        when (v.size) {
            1 -> glUniform1f(at(n), v[0]); 2 -> glUniform2f(at(n), v[0], v[1]); 3 -> glUniform3f(at(n), v[0], v[1], v[2]); else -> glUniform4f(at(n), v[0], v[1], v[2], v[3])
        }
    }
    fun matrix(n: String, m: FloatArray) = apply { glUniformMatrix4fv(at(n), 1, false, m, 0) }
    fun texture(n: String, unit: Int, id: Int, target: Int = GL_TEXTURE_2D) = apply {
        glActiveTexture(GL_TEXTURE0 + unit); glBindTexture(target, id); glUniform1i(at(n), unit)
    }

    fun draw(blend: Boolean = false) {
        if (blend) { glEnable(GL_BLEND); glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA) } else glDisable(GL_BLEND)
        glBindBuffer(GL_ARRAY_BUFFER, 0)
        glEnableVertexAttribArray(0)
        glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, QUAD)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
    }

    companion object {
        private val QUAD = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)); position(0) }
        /** The unit square over the whole target, top row first; [flipped] for a window or encoder, where row 0 is the bottom. */
        val FULL = floatArrayOf(2f, 0f, 0f, 0f, 0f, 2f, 0f, 0f, 0f, 0f, 1f, 0f, -1f, -1f, 0f, 1f)
        val FLIPPED = floatArrayOf(2f, 0f, 0f, 0f, 0f, -2f, 0f, 0f, 0f, 0f, 1f, 0f, -1f, 1f, 0f, 1f)

        private const val VERTEX = """
attribute vec2 aPos; varying vec2 vUv; uniform mat4 uPos;
void main() { vUv = aPos; gl_Position = uPos * vec4(aPos, 0.0, 1.0); }"""

        /** Crop, flip, turn upright, sharpen and colour. */
        private const val GRADE = """
varying vec2 vUv;
uniform float uTurn; uniform vec4 uCrop; uniform vec2 uFlip; uniform vec2 uStep;
uniform float uSharpen; uniform vec3 uTone; uniform vec3 uGain; uniform float uHue; uniform float uInvert;
vec4 src(vec2 p) {
  p = mix(p, 1.0 - p, uFlip);
  p = uCrop.xy + clamp(p, 0.0, 1.0) * (1.0 - uCrop.xy - uCrop.zw);
  if (uTurn > 260.0) p = vec2(1.0 - p.y, p.x); else if (uTurn > 170.0) p = 1.0 - p; else if (uTurn > 80.0) p = vec2(p.y, 1.0 - p.x);
  return pick(p);
}
void main() {
  vec4 c = src(vUv);
  if (uSharpen > 0.0) {
    vec4 n = src(vUv + vec2(uStep.x, 0.0)) + src(vUv - vec2(uStep.x, 0.0)) + src(vUv + vec2(0.0, uStep.y)) + src(vUv - vec2(0.0, uStep.y));
    c.rgb += (c.rgb - n.rgb * 0.25) * uSharpen * 2.0;
  }
  vec3 k = c.rgb / max(c.a, 0.001);
  k = mix(vec3(dot(k, vec3(0.2126, 0.7152, 0.0722))), k, uTone.z);
  k = clamp((k - 0.5) * uTone.y + 0.5 + uTone.x * 0.5, 0.0, 1.0) * uGain;
  if (uHue != 0.0) {
    vec3 axis = vec3(0.57735);
    k = k * cos(uHue) + cross(axis, k) * sin(uHue) + axis * dot(axis, k) * (1.0 - cos(uHue));
  }
  k = mix(k, 1.0 - k, uInvert);
  gl_FragColor = vec4(clamp(k, 0.0, 1.0) * c.a, c.a);
}"""
        const val GRADE_VIDEO = "#extension GL_OES_EGL_image_external : require\nprecision highp float;\nuniform samplerExternalOES uTex; uniform mat4 uTexM;\n" +
            "vec4 pick(vec2 p) { return vec4(texture2D(uTex, (uTexM * vec4(p.x, 1.0 - p.y, 0.0, 1.0)).xy).rgb, 1.0); }" + GRADE
        const val GRADE_STILL = "precision highp float;\nuniform sampler2D uTex;\nvec4 pick(vec2 p) { return texture2D(uTex, p); }" + GRADE

        const val BLUR = """precision highp float; varying vec2 vUv; uniform sampler2D uTex; uniform vec2 uStep; uniform float uSigma;
void main() {
  float gap = max(1.0, uSigma * 2.6 / 20.0); vec4 sum = vec4(0.0); float all = 0.0;
  for (int i = -20; i <= 20; i++) { float d = float(i) * gap; float w = exp(-d * d / (2.0 * uSigma * uSigma)); sum += texture2D(uTex, vUv + uStep * d) * w; all += w; }
  gl_FragColor = sum / all;
}"""

        const val PLACE = """precision highp float; varying vec2 vUv; uniform sampler2D uTex; uniform float uOpacity; uniform float uVignette; uniform float uGrain; uniform float uSeed; uniform vec2 uSize;
void main() {
  vec4 c = texture2D(uTex, vUv);
  if (uGrain > 0.0) {
    vec2 g = floor(vUv * uSize) + uSeed;
    c.rgb = clamp(c.rgb + (fract(sin(dot(g, vec2(12.9898, 78.233))) * 43758.5453) - 0.5) * uGrain * 0.3 * c.a, 0.0, c.a);
  }
  if (uVignette > 0.0) {
    float r = length((vUv - 0.5) * uSize) / (length(uSize) * 0.5); float r0 = 0.75 - 0.4 * uVignette;
    c.rgb *= 1.0 - clamp((r - r0) / (1.05 - r0), 0.0, 1.0) * (0.35 + 0.55 * uVignette);
  }
  gl_FragColor = c * uOpacity;
}"""

        const val FLAT = "precision mediump float; uniform vec4 uColor; void main() { gl_FragColor = uColor; }"

        /** The same pictures as FFmpeg's xfade names in the desktop app's src/export/ffmpeg.ts. */
        const val MIX = """precision highp float; varying vec2 vUv; uniform sampler2D uA; uniform sampler2D uB; uniform float uP; uniform float uKind; uniform vec2 uSize;
vec4 a(vec2 p) { return texture2D(uA, p); }
vec4 b(vec2 p) { return texture2D(uB, p); }
void main() {
  vec2 v = vUv; float p = uP; int k = int(uKind + 0.5); vec4 o;
  if (k == 1) o = mix(a(v), b(v), p);
  else if (k == 2) o = v.x < 1.0 - p ? a(v + vec2(p, 0.0)) : b(v - vec2(1.0 - p, 0.0));
  else if (k == 3) o = mix(a(0.5 + (v - 0.5) / (1.0 + p * 1.5)), b(v), clamp((p - 0.4) / 0.6, 0.0, 1.0));
  else if (k == 4) o = v.x < 1.0 - p ? a(v) : b(v);
  else if (k == 5 || k == 14) { vec4 t = vec4(vec3(k == 14 ? 1.0 : 0.0), 1.0); o = p < 0.5 ? mix(a(v), t, 2.0 * p) : mix(t, b(v), 2.0 * p - 1.0); }
  else if (k == 6) o = v.x < p ? b(v + vec2(1.0 - p, 0.0)) : a(v - vec2(p, 0.0));
  else if (k == 7) o = v.y < 1.0 - p ? a(v + vec2(0.0, p)) : b(v - vec2(0.0, 1.0 - p));
  else if (k == 8) o = v.y < p ? b(v + vec2(0.0, 1.0 - p)) : a(v - vec2(0.0, p));
  else if (k == 9) o = v.x < p ? b(v) : a(v);
  else if (k == 10) o = v.y > 1.0 - p ? b(v) : a(v);
  else if (k == 11) o = v.y < p ? b(v) : a(v);
  else if (k == 12 || k == 13) {
    float f = k == 12 ? p : 1.0 - p; float d = length((v - 0.5) * uSize) - length(uSize) * 0.5 * f; float out_ = clamp(d / 3.0, 0.0, 1.0);
    o = k == 12 ? mix(b(v), a(v), out_) : mix(a(v), b(v), out_);
  } else o = b(v);
  gl_FragColor = vec4(o.rgb, 1.0);
}"""
    }
}
