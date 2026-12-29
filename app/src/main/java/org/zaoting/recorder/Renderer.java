package org.zaoting.recorder;

import android.graphics.*;
import android.opengl.*;
import android.os.Handler;
import android.view.Surface;

import java.nio.*;
import java.util.Locale;

import static android.opengl.EGL14.*;
import static android.opengl.GLES20.*;

/** Camera OES texture -> portrait preview and portrait encoder with a premultiplied text overlay. */
final class Renderer {
    private EGLDisplay display;
    private EGLContext context;
    private EGLConfig config;
    private EGLSurface idle, preview, encoder;
    private Surface previewTarget, movieTarget, source;
    private int viewW, viewH;
    private SurfaceTexture camera;
    private int cameraProgram, textProgram;
    private final int[] textures = new int[2];
    private static final int EXTERNAL = GLES11Ext.GL_TEXTURE_EXTERNAL_OES;
    private final float[] matrix = new float[16];
    private final FloatBuffer vertices = floats(-1,-1,1,-1,-1,1,1,1);
    private final FloatBuffer cameraUV = floats(0,0,1,0,0,1,1,1);
    private final FloatBuffer textUV = floats(0,1,1,1,0,0,1,0);
    private final Bitmap bitmap = Bitmap.createBitmap(Movie.WIDTH,208,Bitmap.Config.ARGB_8888);
    private final Canvas canvas = new Canvas(bitmap);
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private long lastOverlay;
    private float aspect;

    private static FloatBuffer floats(float... entries) {
        FloatBuffer result = ByteBuffer.allocateDirect(entries.length*4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer();
        result.put(entries).rewind();
        return result;
    }

    void init() {
        display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
        int[] n = new int[1];
        check(eglInitialize(display,n,0,n,0));
        int[] attrs = {EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_ALPHA_SIZE,8,
            EGL_RENDERABLE_TYPE,EGL_OPENGL_ES2_BIT,EGL_SURFACE_TYPE,EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
            0x3142,1,EGL_NONE};
        EGLConfig[] configs = new EGLConfig[1];
        check(eglChooseConfig(display,attrs,0,configs,0,1,n,0) && n[0] > 0);
        config = configs[0];
        context = eglCreateContext(display,config,EGL_NO_CONTEXT,
            new int[]{EGL_CONTEXT_CLIENT_VERSION,2,EGL_NONE},0);
        idle = eglCreatePbufferSurface(display,config,new int[]{EGL_WIDTH,1,EGL_HEIGHT,1,EGL_NONE},0);
        current(idle);
        glGenTextures(2,textures,0);
        for (int i=0; i<2; i++) {
            int target = i==0 ? EXTERNAL : GL_TEXTURE_2D;
            glBindTexture(target,textures[i]);
            glTexParameteri(target,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
            glTexParameteri(target,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
            glTexParameteri(target,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
            glTexParameteri(target,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
        }
        cameraProgram = program(true);
        textProgram = program(false);
        paint.setTextSize(33);
        paint.setTextAlign(Paint.Align.RIGHT);
        paint.setShadowLayer(5,1,2,Color.BLACK);
    }

    Surface camera(int w, int h, int rotation, Handler thread, Runnable listener) {
        current(idle);
        if (source != null) source.release();
        if (camera != null) camera.release();
        camera = new SurfaceTexture(textures[0]);
        camera.setDefaultBufferSize(w,h);
        camera.setOnFrameAvailableListener(s -> { if (camera == s) listener.run(); },thread);
        source = new Surface(camera);
        aspect = rotation % 180 == 0 ? (float)w/h : (float)h/w;
        float[] uv = switch (rotation) {
            case 90 -> new float[]{1,0,1,1,0,0,0,1};
            case 180 -> new float[]{1,1,0,1,1,0,0,0};
            case 270 -> new float[]{0,1,0,0,1,1,1,0};
            default -> new float[]{0,0,1,0,0,1,1,1};
        };
        cameraUV.put(uv).rewind();
        return source;
    }

    void setPreview(Surface target,int w,int h) {
        current(idle);
        if (preview != null) eglDestroySurface(display,preview);
        if (previewTarget != null) previewTarget.release();
        previewTarget = target;
        viewW = w;
        viewH = h;
        preview = window(target);
    }

    void setEncoder(Surface target) {
        current(idle);
        if (encoder != null) eglDestroySurface(display,encoder);
        if (movieTarget != null) movieTarget.release();
        movieTarget = target;
        encoder = window(target);
        lastOverlay = 0;
    }

    void render(Movie movie, double db, int limit) throws Exception {
        current(idle);
        camera.updateTexImage();
        camera.getTransformMatrix(matrix);
        if (encoder != null && movie != null) {
            long pts = movie.elapsedUs();
            current(encoder);
            drawCamera(Movie.WIDTH,Movie.HEIGHT);
            if (movie.watermark) {
                long now = movie.startTime + pts/1000;
                if (now-lastOverlay >= 100) {
                    overlay(movie,db,limit,now);
                    lastOverlay = now;
                }
                glViewport(0,Movie.HEIGHT-bitmap.getHeight(),bitmap.getWidth(),bitmap.getHeight());
                glEnable(GL_BLEND);
                glBlendFunc(GL_ONE,GL_ONE_MINUS_SRC_ALPHA);
                draw(textProgram,GL_TEXTURE_2D,textures[1],textUV);
                glDisable(GL_BLEND);
            }
            EGLExt.eglPresentationTimeANDROID(display,encoder,pts*1000);
            check(eglSwapBuffers(display,encoder));
            movie.onFrame();
        }
        if (preview != null && previewTarget.isValid()) {
            if (eglMakeCurrent(display,preview,preview,context)) {
                drawCamera(viewW,viewH);
                if (!eglSwapBuffers(display,preview)) setPreview(null,0,0);
            }
        }
    }

    private void overlay(Movie movie, double db, int limit, long now) {
        bitmap.eraseColor(Color.TRANSPARENT);
        paint.setColor(db >= limit ? 0xffff4b56 : Color.WHITE);
        String level = String.format(Locale.CHINA,"实时估算: %.1f dB",db);
        if (db >= limit) level += String.format(Locale.CHINA,"  高于标记值 %.1f dB",db-limit);
        canvas.drawText(level,697,46,paint);
        paint.setColor(Color.WHITE);
        canvas.drawText("录制时间: "+Store.stamp(now),697,89,paint);
        canvas.drawText("类型: "+movie.type,697,132,paint);
        if (!movie.place.isEmpty()) canvas.drawText("位置: "+movie.place,697,175,paint);
        glBindTexture(GL_TEXTURE_2D,textures[1]);
        GLUtils.texImage2D(GL_TEXTURE_2D,0,bitmap,0);
    }

    private void drawCamera(int w,int h) {
        int rw = Math.max(w,Math.round(h*aspect)), rh = Math.max(h,Math.round(w/aspect));
        glViewport((w-rw)/2,(h-rh)/2,rw,rh);
        draw(cameraProgram,EXTERNAL,textures[0],cameraUV);
    }

    private void draw(int p,int target,int texture,FloatBuffer uv) {
        glUseProgram(p);
        glBindTexture(target,texture);
        glEnableVertexAttribArray(0);
        glEnableVertexAttribArray(1);
        glVertexAttribPointer(0,2,GL_FLOAT,false,0,vertices);
        glVertexAttribPointer(1,2,GL_FLOAT,false,0,uv);
        if (target == EXTERNAL)
            glUniformMatrix4fv(glGetUniformLocation(p,"transform"),1,false,matrix,0);
        glDrawArrays(GL_TRIANGLE_STRIP,0,4);
    }

    private static int program(boolean external) {
        String vertex = "attribute vec4 pos; attribute vec2 tex; uniform mat4 transform; varying vec2 uv;"
            + "void main() { gl_Position=pos; uv=" + (external ? "(transform*vec4(tex,0.,1.)).xy" : "tex") + "; }";
        String fragment = (external ? "#extension GL_OES_EGL_image_external : require\n" : "")
            + "precision mediump float; varying vec2 uv; uniform "
            + (external ? "samplerExternalOES" : "sampler2D")
            + " source; void main(){gl_FragColor=texture2D(source,uv);}";
        int p = glCreateProgram();
        for (int type : new int[]{GL_VERTEX_SHADER,GL_FRAGMENT_SHADER}) {
            int shader = glCreateShader(type);
            glShaderSource(shader,type==GL_VERTEX_SHADER ? vertex : fragment);
            glCompileShader(shader);
            glAttachShader(p,shader);
            glDeleteShader(shader);
        }
        glBindAttribLocation(p,0,"pos");
        glBindAttribLocation(p,1,"tex");
        glLinkProgram(p);
        int[] ok = new int[1];
        glGetProgramiv(p,GL_LINK_STATUS,ok,0);
        if (ok[0]==0) throw new IllegalStateException(glGetProgramInfoLog(p));
        return p;
    }

    private EGLSurface window(Surface target) {
        if (target == null || !target.isValid()) return null;
        EGLSurface s = eglCreateWindowSurface(display,config,target,new int[]{EGL_NONE},0);
        check(s != EGL_NO_SURFACE);
        return s;
    }

    private void current(EGLSurface surface) { check(eglMakeCurrent(display,surface,surface,context)); }
    private static void check(boolean valid) {
        if (!valid) throw new IllegalStateException("EGL "+Integer.toHexString(eglGetError()));
    }

    void close() {
        if (display == null || idle == null || idle == EGL_NO_SURFACE) return;
        setPreview(null,0,0);
        setEncoder(null);
        if (source != null) source.release();
        if (camera != null) camera.release();
        camera = null;
        eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
        eglDestroySurface(display,idle);
        eglDestroyContext(display,context);
        eglReleaseThread();
        eglTerminate(display);
        bitmap.recycle();
    }
}
