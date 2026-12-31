package com.aurora.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.SurfaceTexture
import android.net.Uri
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.View
import android.widget.Toast
import android.widget.VideoView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

class LiveWallpaperShaderEngine(
    private val context: Context,
    private val glView: GLSurfaceView,
    private val fallbackView: VideoView,
    private val onVideoChanged: (Uri) -> Unit,
    private val onPlaybackError: () -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val renderer = WallpaperRenderer(
        onSurfaceReady = { surface -> mainHandler.post { surfaceReady(surface) } },
        onFailure = { mainHandler.post { fallBackToVideoView() } }
    )
    private var mediaPlayer: android.media.MediaPlayer? = null
    private var outputSurface: Surface? = null
    private var pendingUri: Uri? = null
    private var pendingFileName = ""
    private var currentUri: Uri? = null
    private var playlist: List<WallpaperVideo> = emptyList()
    private var playlistIndex = 0
    private var pendingLooping = true
    private var ready = false
    private var failed = false
    private var released = false
    private var playbackGeneration = 0
    private var fadeAnimator: ValueAnimator? = null

    init {
        glView.setEGLContextClientVersion(2)
        glView.setEGLConfigChooser(8, 8, 8, 8, 0, 0)
        glView.preserveEGLContextOnPause = true
        glView.setRenderer(renderer)
        glView.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        glView.visibility = View.VISIBLE
        glView.alpha = 0f
        fallbackView.visibility = View.GONE
    }

    fun play(uri: Uri, fileName: String = uri.lastPathSegment.orEmpty()) {
        playlist = emptyList()
        beginPlayback(uri, fileName, looping = true)
    }

    fun playPlaylist(videos: List<WallpaperVideo>, startUri: Uri? = null) {
        if (videos.isEmpty()) {
            stop()
            return
        }
        playlist = videos
        playlistIndex = videos.indexOfFirst { it.uri == startUri }.takeIf { it >= 0 } ?: 0
        val video = playlist[playlistIndex]
        beginPlayback(video.uri, video.fileName, looping = false)
    }

    private fun beginPlayback(uri: Uri, fileName: String, looping: Boolean) {
        val generation = ++playbackGeneration
        pendingUri = uri
        pendingFileName = fileName
        pendingLooping = looping
        fadeAnimator?.cancel()
        releaseMediaPlayer()
        fallbackView.animate().cancel()
        fallbackView.stopPlayback()
        fallbackView.setOnPreparedListener(null)
        fallbackView.setOnErrorListener(null)
        fallbackView.setOnCompletionListener(null)
        currentUri = null
        renderer.opacity = 0f
        glView.visibility = if (failed) View.GONE else View.VISIBLE
        glView.alpha = if (failed) 0f else 1f
        fallbackView.visibility = if (failed) View.VISIBLE else View.GONE
        if (failed) {
            playFallback(uri, generation)
        } else if (ready) {
            switchVideo(uri, generation)
        }
    }

    fun setAdjustments(adjustments: PictureAdjustments) {
        renderer.setAdjustments(adjustments)
        glView.requestRender()
    }

    fun stop() {
        playbackGeneration++
        fadeAnimator?.cancel()
        releaseMediaPlayer()
        playlist = emptyList()
        fallbackView.stopPlayback()
        fallbackView.setOnPreparedListener(null)
        fallbackView.setOnErrorListener(null)
        fallbackView.setOnCompletionListener(null)
        currentUri = null
        pendingUri = null
        fallbackView.visibility = View.GONE
        renderer.opacity = 0f
        glView.visibility = if (failed) View.GONE else View.VISIBLE
        glView.alpha = 0f
    }

    fun pause() {
        try {
            mediaPlayer?.pause()
        } catch (_: IllegalStateException) {
            Unit
        }
        if (fallbackView.isPlaying) fallbackView.pause()
        glView.onPause()
    }

    fun resume() {
        glView.onResume()
        if (failed) {
            if (!fallbackView.isPlaying && currentUri != null) fallbackView.start()
        } else {
            try {
                mediaPlayer?.start()
            } catch (_: IllegalStateException) {
                Unit
            }
        }
    }

    fun release() {
        released = true
        releaseMediaPlayer()
        fallbackView.stopPlayback()
        fallbackView.setOnPreparedListener(null)
        fallbackView.setOnErrorListener(null)
        fallbackView.setOnCompletionListener(null)
        outputSurface?.release()
        outputSurface = null
        renderer.release()
    }

    private fun surfaceReady(surface: Surface) {
        if (released) {
            surface.release()
            return
        }
        outputSurface?.release()
        outputSurface = surface
        ready = true
        pendingUri?.let { switchVideo(it, playbackGeneration) }
    }

    private fun switchVideo(uri: Uri, generation: Int) {
        if (released || failed) return
        prepareVideo(uri, generation)
    }

    private fun prepareVideo(uri: Uri, generation: Int) {
        if (released || failed || generation != playbackGeneration) return
        val player = android.media.MediaPlayer().also { mediaPlayer = it }
        try {
            player.setSurface(outputSurface)
            player.setVolume(0f, 0f)
            player.isLooping = pendingLooping
            player.setOnPreparedListener { prepared ->
                if (released || failed || generation != playbackGeneration) return@setOnPreparedListener
                prepared.start()
                currentUri = uri
                onVideoChanged(uri)
                Toast.makeText(context, "Playing: $pendingFileName", Toast.LENGTH_SHORT).show()
                fade(renderer.opacity, 1f, 420L)
            }
            player.setOnCompletionListener {
                if (generation == playbackGeneration) advancePlaylist()
            }
            player.setOnErrorListener { _, _, _ ->
                fallBackToVideoView(generation)
                true
            }
            player.setDataSource(context, uri)
            player.prepareAsync()
        } catch (_: Exception) {
            fallBackToVideoView(generation)
        }
    }

    private fun fallBackToVideoView(generation: Int = playbackGeneration) {
        if (failed || released || generation != playbackGeneration) return
        failed = true
        ready = false
        releaseMediaPlayer()
        glView.visibility = View.GONE
        fallbackView.visibility = View.VISIBLE
        pendingUri?.let { playFallback(it, generation) }
    }

    private fun playFallback(uri: Uri, generation: Int) {
        fallbackView.animate().cancel()
        fallbackView.stopPlayback()
        fallbackView.alpha = 0f
        fallbackView.setOnPreparedListener { player ->
            if (released || generation != playbackGeneration) return@setOnPreparedListener
            player.isLooping = pendingLooping
            player.setVolume(0f, 0f)
            fallbackView.start()
            fallbackView.animate().alpha(1f).setDuration(420L).start()
            currentUri = uri
            onVideoChanged(uri)
            Toast.makeText(context, "Playing: $pendingFileName", Toast.LENGTH_SHORT).show()
        }
        fallbackView.setOnCompletionListener { advancePlaylist() }
        fallbackView.setOnErrorListener { _, _, _ ->
            if (generation != playbackGeneration) return@setOnErrorListener true
            fallbackView.visibility = View.GONE
            onPlaybackError()
            true
        }
        try {
            fallbackView.setVideoURI(uri)
        } catch (_: Exception) {
            if (generation == playbackGeneration) {
                fallbackView.visibility = View.GONE
                onPlaybackError()
            }
        }
    }

    private fun advancePlaylist() {
        if (playlist.isEmpty() || released) return
        playlistIndex = (playlistIndex + 1) % playlist.size
        val next = playlist[playlistIndex]
        beginPlayback(next.uri, next.fileName, looping = false)
    }

    private fun releaseMediaPlayer() {
        val player = mediaPlayer ?: return
        mediaPlayer = null
        player.setOnPreparedListener(null)
        player.setOnCompletionListener(null)
        player.setOnErrorListener(null)
        try {
            player.stop()
        } catch (_: IllegalStateException) {
            Unit
        }
        try {
            player.reset()
        } catch (_: IllegalStateException) {
            Unit
        }
        player.release()
    }

    private fun fade(from: Float, to: Float, duration: Long, end: (() -> Unit)? = null) {
        fadeAnimator?.cancel()
        fadeAnimator = ValueAnimator.ofFloat(from, to).apply {
            this.duration = duration
            addUpdateListener { renderer.opacity = it.animatedValue as Float }
            var cancelled = false
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: android.animation.Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!cancelled) end?.invoke()
                }
            })
            start()
        }
    }

    private class WallpaperRenderer(
        private val onSurfaceReady: (Surface) -> Unit,
        private val onFailure: () -> Unit
    ) : GLSurfaceView.Renderer {
        @Volatile var opacity = 0f
        private var adjustments = PictureAdjustments()
        private var textureId = 0
        private var program = 0
        private var texture: SurfaceTexture? = null
        private val vertices = floatBuffer(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
        private val coordinates = floatBuffer(floatArrayOf(0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f))
        @Volatile private var didFail = false

        @Synchronized fun setAdjustments(value: PictureAdjustments) {
            adjustments = value
        }

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            try {
                program = createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
                val textures = IntArray(1)
                GLES20.glGenTextures(1, textures, 0)
                textureId = textures[0]
                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
                GLES20.glTexParameteri(
                    GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                    GLES20.GL_TEXTURE_MIN_FILTER,
                    GLES20.GL_LINEAR
                )
                GLES20.glTexParameteri(
                    GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                    GLES20.GL_TEXTURE_MAG_FILTER,
                    GLES20.GL_LINEAR
                )
                GLES20.glTexParameteri(
                    GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                    GLES20.GL_TEXTURE_WRAP_S,
                    GLES20.GL_CLAMP_TO_EDGE
                )
                GLES20.glTexParameteri(
                    GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                    GLES20.GL_TEXTURE_WRAP_T,
                    GLES20.GL_CLAMP_TO_EDGE
                )
                val newTexture = SurfaceTexture(textureId)
                texture?.release()
                texture = newTexture
                onSurfaceReady(Surface(newTexture))
            } catch (_: Exception) {
                fail()
            } catch (_: LinkageError) {
                fail()
            }
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            GLES20.glViewport(0, 0, width, height)
        }

        override fun onDrawFrame(gl: GL10?) {
            if (didFail || program == 0) return
            try {
                texture?.updateTexImage()
                GLES20.glClearColor(0f, 0f, 0f, 1f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                GLES20.glUseProgram(program)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uTexture"), 0)
                GLES20.glUniform2f(
                    GLES20.glGetUniformLocation(program, "uTexel"),
                    1f / 3840f,
                    1f / 2160f
                )
                val values = synchronized(this) { adjustments }
                GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uBrightness"), values.brightness)
                GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uContrast"), values.contrast)
                GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uSaturation"), values.saturation)
                GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uSharpness"), values.sharpness)
                GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uBlur"), values.blur)
                GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uOpacity"), opacity)
                val position = GLES20.glGetAttribLocation(program, "aPosition")
                val coordinate = GLES20.glGetAttribLocation(program, "aTexCoord")
                GLES20.glEnableVertexAttribArray(position)
                GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 0, vertices)
                GLES20.glEnableVertexAttribArray(coordinate)
                GLES20.glVertexAttribPointer(coordinate, 2, GLES20.GL_FLOAT, false, 0, coordinates)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                GLES20.glDisableVertexAttribArray(position)
                GLES20.glDisableVertexAttribArray(coordinate)
            } catch (_: Exception) {
                fail()
            }
        }

        fun release() {
            texture?.release()
            texture = null
        }

        private fun fail() {
            if (didFail) return
            didFail = true
            onFailure()
        }

        private fun floatBuffer(values: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder())
                .asFloatBuffer().apply { put(values); position(0) }

        private fun createProgram(vertexSource: String, fragmentSource: String): Int {
            val vertex = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
            val fragment = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
            val result = GLES20.glCreateProgram()
            GLES20.glAttachShader(result, vertex)
            GLES20.glAttachShader(result, fragment)
            GLES20.glLinkProgram(result)
            val status = IntArray(1)
            GLES20.glGetProgramiv(result, GLES20.GL_LINK_STATUS, status, 0)
            if (status[0] == 0) {
                val message = GLES20.glGetProgramInfoLog(result)
                GLES20.glDeleteProgram(result)
                throw IllegalStateException("Shader link failed: $message")
            }
            GLES20.glDeleteShader(vertex)
            GLES20.glDeleteShader(fragment)
            return result
        }

        private fun compileShader(type: Int, source: String): Int {
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, source)
            GLES20.glCompileShader(shader)
            val status = IntArray(1)
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
            if (status[0] == 0) {
                val message = GLES20.glGetShaderInfoLog(shader)
                GLES20.glDeleteShader(shader)
                throw IllegalStateException("Shader compile failed: $message")
            }
            return shader
        }

        companion object {
            private const val VERTEX_SHADER = """
                attribute vec4 aPosition;
                attribute vec2 aTexCoord;
                varying vec2 vTexCoord;
                void main() {
                    gl_Position = aPosition;
                    vTexCoord = aTexCoord;
                }
            """

            private const val FRAGMENT_SHADER = """
                #extension GL_OES_EGL_image_external : require
                precision highp float;
                uniform samplerExternalOES uTexture;
                uniform vec2 uTexel;
                uniform float uBrightness;
                uniform float uContrast;
                uniform float uSaturation;
                uniform float uSharpness;
                uniform float uBlur;
                uniform float uOpacity;
                varying vec2 vTexCoord;
                void main() {
                    vec3 center = texture2D(uTexture, vTexCoord).rgb;
                    vec3 north = texture2D(uTexture, vTexCoord + vec2(0.0, uTexel.y)).rgb;
                    vec3 south = texture2D(uTexture, vTexCoord - vec2(0.0, uTexel.y)).rgb;
                    vec3 east = texture2D(uTexture, vTexCoord + vec2(uTexel.x, 0.0)).rgb;
                    vec3 west = texture2D(uTexture, vTexCoord - vec2(uTexel.x, 0.0)).rgb;
                    vec3 soft = (north + south + east + west) * 0.25;
                    vec3 color = mix(center + (center - soft) * uSharpness, soft, uBlur);
                    color = (color - 0.5) * uContrast + 0.5;
                    color *= uBrightness;
                    float luma = dot(color, vec3(0.2126, 0.7152, 0.0722));
                    color = mix(vec3(luma), color, uSaturation);
                    float chroma = max(max(color.r, color.g), color.b) -
                                   min(min(color.r, color.g), color.b);
                    float vibrance = clamp(1.0 - chroma, 0.0, 1.0);
                    color += vec3(-0.008, 0.006, 0.018) * vibrance;
                    color = (color - 0.5) * 1.035 + 0.5;
                    color = clamp(color, 0.0, 1.0);
                    gl_FragColor = vec4(color * uOpacity, 1.0);
                }
            """
        }
    }
}
