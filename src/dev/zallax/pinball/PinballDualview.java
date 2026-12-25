package dev.zallax.pinball;

import android.app.Presentation;
import android.content.Context;
import android.graphics.SurfaceTexture;
import android.hardware.display.DisplayManager;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Log;
import android.view.Display;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Scanner;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.libsdl.app.SDLActivity;
import org.libsdl.app.SDLSurface;

/**
 * New Poke Pinball over the two screens of the Anbernic RG DDS (a change to
 * "New Poke Pinball Ruby and Sapphire" by Zallax and contributors,
 * https://github.com/ZallaxDev/new-pokepinball, CC BY-NC-SA 4.0).
 *
 * The game draws into a SurfaceTexture. A table is one upright picture: its
 * upper part goes to the upper screen, the rest to the lower one, both the
 * full width. The menus and the intro have the upper screen to themselves
 * (native/dual.c sees which it is), the lower one then their colours alone.
 * Without a second screen it is the game as it was. Its own updates get all
 * this too before they are installed (Patcher).
 */
public class PinballDualview extends PinballActivity {
    private static final String TAG = "Dualview";
    /** The picture's width; a file dual.txt in the data folder may give another. */
    private static final int WIDTH = 960;

    private final Handler ui = new Handler(Looper.getMainLooper());
    /** While it is there, the game has not yet run well since it was started. */
    private static final String TRYING = "dual.trying";
    private static boolean helper;
    /** The bonus tables' "Height" for two screens (-100 to 100). */
    private static final int BONUS_LOOK = -40;

    private Splitter splitter;
    private Lower lower;
    private boolean upperFocus, lowerFocus;
    private final Runnable focusGone = () -> { if (!upperFocus && !lowerFocus) super.onWindowFocusChanged(false); };

    /** native/dual.c: true when the game now asks it what goes where. */
    private static native boolean layout(int wide, int high, int top, int menuWide, int menuHigh);

    @Override
    protected String[] getLibraries() {
        File trying = new File(getFilesDir(), TRYING);
        // twice not got anywhere (a later version it does not suit): without it
        helper = second() != null && trying.length() < 2;
        if (helper) bonusCamera();
        return helper ? new String[] {"SDL2", "dual", "main"} /* the last one is started */ : super.getLibraries();
    }

    /** One byte more at each start, none once it has run for a while. */
    private void trying(boolean over) {
        File f = new File(getFilesDir(), TRYING);
        if (over) {
            f.delete();
            return;
        }
        try (java.io.FileOutputStream o = new java.io.FileOutputStream(f, true)) {
            o.write(1);
        } catch (java.io.IOException e) {
            Log.w(TAG, "trying", e);
        }
    }

    private Display second() {
        for (Display d : getSystemService(DisplayManager.class).getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)) {
            if (d.getDisplayId() != Display.DEFAULT_DISPLAY) return d;
        }
        return null;
    }

    /**
     * The bonus tables are small: as the game has them, the seam goes through the Pokémon at
     * their far end, over a lower screen half full of the machine's front. Their own "Height"
     * (Options, on such a table) is moved once, which puts them on the lower screen whole; after
     * that it is the player's. The settings must be there already, or the game would take these
     * for old ones: with a new game that is at its second start.
     */
    private void bonusCamera() {
        File done = new File(getFilesDir(), "dual.bonus"), file = new File(getExternalFilesDir(null), "settings.txt");
        if (done.exists() || !file.exists()) return;
        String look = null;
        boolean whole = false;
        try (Scanner s = new Scanner(file)) {
            while (s.hasNextLine()) {
                String[] w = s.nextLine().trim().split(" ");
                if (w[0].equals("bonus_look") && w.length > 1) look = w[1];
                whole |= w[0].equals("version_played");
            }
        } catch (java.io.IOException e) {
            return;
        }
        if (look == null || !whole) return;
        try {
            // (of two lines with one name the game takes the last)
            if (look.equals("0"))
                try (java.io.FileWriter o = new java.io.FileWriter(file, true)) {
                    o.write("\nbonus_look " + BONUS_LOOK + "\n");
                }
            done.createNewFile();
        } catch (java.io.IOException e) {
            Log.w(TAG, "bonus camera", e);
        }
    }

    private int pictureWidth() {
        try (Scanner s = new Scanner(new File(getExternalFilesDir(null), "dual.txt"))) {
            return Math.max(320, Math.min(1440, s.nextInt())) & ~7;
        } catch (Exception e) {
            return WIDTH;
        }
    }

    @Override
    protected SDLSurface createSDLSurface(Context context) {
        Display d = second();
        if (d == null) return super.createSDLSurface(context);
        android.graphics.Point a = new android.graphics.Point(), b = new android.graphics.Point();
        getWindowManager().getDefaultDisplay().getRealSize(a);
        d.getRealSize(b);
        int w = pictureWidth(), top = Math.round(w * (float) a.y / a.x), bottom = Math.round(w * (float) b.y / b.x);
        try {
            helper = helper && layout(w, top + bottom, top, a.x, a.y);
        } catch (UnsatisfiedLinkError e) {
            helper = false;
        }
        Log.i(TAG, "picture " + w + "x" + (top + bottom) + ", upper part " + top + (helper ? ", menus " + a.x + "x" + a.y : ""));
        splitter = new Splitter(w, top, bottom, helper ? a.x : 0, helper ? a.y : 0);
        if (helper) {
            trying(false);
            ui.postDelayed(() -> trying(true), 15000);
        }
        return new Upper(context);
    }

    /* The game's own update: the two screens put in first, then to Android's installer. */

    /** 0: being made; -1: it could not be; 1: with the installer. */
    private volatile int update = 1;

    @Override
    public void installUpdate(String path, String sha256) {
        if (update == 0) return;
        update = 0;
        ui.post(() -> android.widget.Toast.makeText(this, "Update aanpassen voor twee schermen\u2026", android.widget.Toast.LENGTH_LONG).show());
        new Thread(() -> {
            File made = new File(getCacheDir(), "update-dual.apk"), work = new File(getCacheDir(), "update-dual.tmp");
            try {
                if (!Patcher.sha256(new File(path)).equals(sha256)) throw new java.io.IOException("the APK is not the one that was checked");
                long t = android.os.SystemClock.elapsedRealtime();
                Patcher.patch(new File(path), name -> { try (java.io.InputStream in = getAssets().open("dual/" + name)) { return Patcher.all(in); } }, android.os.Build.SUPPORTED_ABIS[0], work, made);
                Log.i(TAG, "update made in " + (android.os.SystemClock.elapsedRealtime() - t) + " ms");
                UpdateInstall.start(this, made.getPath(), Patcher.sha256(made));
                update = 1;
            } catch (Exception | OutOfMemoryError e) {
                Log.e(TAG, "update", e);
                update = -1;
            } finally {
                work.delete();
            }
        }, "update-dual").start();
    }

    @Override
    public int installAnswer() {
        return update == 1 ? super.installAnswer() : update;
    }

    /** The picture is upright whatever way the console is: never turned. */
    @Override
    public void setOrientationBis(int w, int h, boolean resizable, String hint) {
        if (splitter == null) super.setOrientationBis(w, h, resizable, hint);
    }

    @Override
    protected void onStart() {
        super.onStart();
        showLower();
    }

    @Override
    protected void onResume() {
        super.onResume();
        showLower();
    }

    @Override
    protected void onStop() {
        if (helper) trying(true);       // left by the player, not by itself
        if (lower != null) {
            lower.dismiss();
            lower = null;
            lowerFocus = false;
        }
        super.onStop();
    }

    private void showLower() {
        Display d = second();
        if (splitter == null || lower != null || d == null) return;
        try {
            lower = new Lower(this, d);
            lower.show();
        } catch (WindowManager.InvalidDisplayException e) {
            lower = null;
        }
    }

    /** The game has the focus while either screen has it (SDL would pause it when a finger touches the lower one). */
    @Override
    public void onWindowFocusChanged(boolean has) {
        if (splitter == null) {
            super.onWindowFocusChanged(has);
            return;
        }
        upperFocus = has;
        focus();
    }

    private void focus() {
        ui.removeCallbacks(focusGone);
        if (!upperFocus && !lowerFocus) ui.postDelayed(focusGone, 250);
        else if (!mHasFocus || upperFocus) super.onWindowFocusChanged(true);
    }

    private static void fullscreen(Window w) {
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (android.os.Build.VERSION.SDK_INT < 30) return;
        w.getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        w.setDecorFitsSystemWindows(false);
        WindowInsetsController c = w.getDecorView().getWindowInsetsController();
        if (c != null) {
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            c.hide(WindowInsets.Type.systemBars());
        }
    }

    private final java.util.BitSet fingers = new java.util.BitSet();

    /** A finger on one of the screens, given to the game at its place in the whole picture. */
    private boolean finger(View v, MotionEvent e, boolean below) {
        int action = e.getActionMasked(), device = e.getDeviceId() < 0 ? e.getDeviceId() - 1 : e.getDeviceId();
        boolean one = action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_UP
                || action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP;
        if (!one && action != MotionEvent.ACTION_MOVE && action != MotionEvent.ACTION_CANCEL) return true;
        float part = (float) splitter.top / splitter.height;
        boolean spread = splitter.spread;
        for (int i = one ? e.getActionIndex() : 0; i < (one ? e.getActionIndex() + 1 : e.getPointerCount()); i++) {
            float x = e.getX(i) / v.getWidth(), y = e.getY(i) / v.getHeight();
            int id = e.getPointerId(i) + (below ? 32 : 0);
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
                if (below && !spread) continue;         // nothing to touch there
                fingers.set(id);
            } else if (!fingers.get(id)) continue;
            if (action != MotionEvent.ACTION_MOVE) fingers.set(id, action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN);
            SDLActivity.onNativeTouch(device, id,
                    action == MotionEvent.ACTION_CANCEL ? MotionEvent.ACTION_UP : action,
                    x, !spread ? (below ? 1 : y) : below ? part + y * (1 - part) : y * part, Math.min(1, e.getPressure(i)));
        }
        return true;
    }

    /** SDL's surface, on the upper screen: the game draws in the splitter's instead of in this one. */
    private final class Upper extends SDLSurface {
        Upper(Context c) {
            super(c);
        }

        @Override
        public Surface getNativeSurface() {
            return splitter.surface;
        }

        @Override
        public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) {
            splitter.window(0, holder.getSurface(), w, h);
            if (mSingleton == null) return;
            mWidth = splitter.fullWidth;
            mHeight = splitter.fullHeight;
            nativeSetScreenResolution(splitter.fullWidth, splitter.fullHeight, splitter.fullWidth, splitter.fullHeight, mDisplay.getRefreshRate());
            onNativeResize();
            onNativeSurfaceChanged();
            mIsSurfaceReady = true;
            mNextNativeState = NativeState.RESUMED;
            handleNativeState();
        }

        @Override
        public void surfaceDestroyed(SurfaceHolder holder) {
            super.surfaceDestroyed(holder);
            splitter.window(0, null, 0, 0);
        }

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            return e.isFromSource(InputDevice.SOURCE_MOUSE) || finger(v, e, false);
        }
    }

    /** The lower screen: the picture's lower part, and its keys and touches for the game too. */
    private final class Lower extends Presentation {
        Lower(Context c, Display d) {
            super(c, d);
            setCancelable(false);
        }

        @Override
        protected void onCreate(Bundle b) {
            super.onCreate(b);
            fullscreen(getWindow());
            SurfaceView v = new SurfaceView(getContext());
            v.getHolder().addCallback(new SurfaceHolder.Callback() {
                @Override public void surfaceCreated(SurfaceHolder h) { }
                @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int hh) { splitter.window(1, h.getSurface(), w, hh); }
                @Override public void surfaceDestroyed(SurfaceHolder h) { splitter.window(1, null, 0, 0); }
            });
            v.setOnTouchListener((view, e) -> e.isFromSource(InputDevice.SOURCE_MOUSE) || finger(view, e, true));
            setContentView(v);
        }

        @Override
        public void onWindowFocusChanged(boolean has) {
            super.onWindowFocusChanged(has);
            if (lower != this) return;
            lowerFocus = has;
            focus();
        }

        @Override
        public boolean dispatchKeyEvent(KeyEvent e) {
            int k = e.getKeyCode();
            if (k == KeyEvent.KEYCODE_VOLUME_DOWN || k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_CAMERA) return false;
            return SDLActivity.handleKeyEvent(mSurface, k, e, null) || super.dispatchKeyEvent(e);
        }

        @Override
        public boolean dispatchGenericMotionEvent(MotionEvent e) {
            return ((View.OnGenericMotionListener) (Object) getMotionListener()).onGenericMotion(mSurface, e) || super.dispatchGenericMotionEvent(e);
        }
    }

    /** Draws each picture of the game on the two screens, on a thread of its own. */
    private static final class Splitter {
        final int width, height, top, menuWidth, menuHeight, fullWidth, fullHeight;
        volatile Surface surface; // what the game draws in
        volatile boolean spread = true; // over both screens, or all on the upper one

        private static final int SOFT_WIDTH = 32, SOFT_HEIGHT = 24;
        private final int[] soft = new int[2], softTarget = new int[2];
        private int softener, blurrer;
        private float dark;
        private final Handler thread;
        private final EGLSurface[] windows = new EGLSurface[2];
        private final int[][] sizes = new int[2][2];
        private final float[] matrix = new float[16];
        private final FloatBuffer corners = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer();
        private EGLDisplay display;
        private EGLConfig config;
        private EGLContext context;
        private EGLSurface none;
        private SurfaceTexture picture;
        private int texture, program;
        private boolean drawn;

        /** The menus' size is 0 when they are not told apart. */
        Splitter(int width, int top, int bottom, int menuWidth, int menuHeight) {
            this.width = width;
            this.top = top;
            this.height = top + bottom;
            this.menuWidth = menuWidth;
            this.menuHeight = menuHeight;
            fullWidth = Math.max(width, menuWidth);
            fullHeight = Math.max(height, menuHeight);
            HandlerThread t = new HandlerThread("splitter", android.os.Process.THREAD_PRIORITY_DISPLAY);
            t.start();
            thread = new Handler(t.getLooper());
            wait(this::init);
        }

        private void wait(Runnable r) {
            CountDownLatch done = new CountDownLatch(1);
            thread.post(() -> { try { r.run(); } catch (RuntimeException e) { Log.e(TAG, "splitter", e); } finally { done.countDown(); } });
            try { done.await(3, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }

        /** A screen's surface, or none: back only when the old one is no longer used. */
        void window(int i, Surface s, int w, int h) {
            wait(() -> {
                if (windows[i] != null) {
                    EGL14.eglMakeCurrent(display, none, none, context);
                    EGL14.eglDestroySurface(display, windows[i]);
                    windows[i] = null;
                }
                if (s == null || !s.isValid()) return;
                EGLSurface made = EGL14.eglCreateWindowSurface(display, config, s, new int[] {EGL14.EGL_NONE}, 0);
                if (made == null || made == EGL14.EGL_NO_SURFACE) { Log.e(TAG, "no window " + i + ": " + EGL14.eglGetError()); return; }
                windows[i] = made;
                sizes[i][0] = w;
                sizes[i][1] = h;
                draw(i);
            });
        }

        private void init() {
            int[] n = new int[1];
            EGLConfig[] found = new EGLConfig[1];
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            EGL14.eglInitialize(display, n, 0, n, 0);
            EGL14.eglChooseConfig(display, new int[] {EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT | EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE}, 0, found, 0, 1, n, 0);
            config = found[0];
            context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT,
                    new int[] {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
            none = EGL14.eglCreatePbufferSurface(display, config, new int[] {EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE}, 0);
            EGL14.eglMakeCurrent(display, none, none, context);
            String vertex = "attribute vec2 p; uniform mat4 m; uniform vec4 part; varying vec2 uv;"
                    + "void main() { uv = (m * vec4(mix(part.xy, part.zw, p * .5 + .5), 0., 1.)).xy; gl_Position = vec4(p, 0., 1.); }";
            String head = "precision highp float; varying vec2 uv; uniform float light; uniform vec2 step;";
            String outer = "#extension GL_OES_EGL_image_external : require\n" + head + "uniform samplerExternalOES s;";
            program = program(vertex, outer + "void main() { gl_FragColor = vec4(texture2D(s, uv).rgb * light, 1.); }");
            // the picture made very small, and that blurred
            softener = program(vertex, outer + "void main() { vec3 c = vec3(0.); for (int y = 0; y < 4; y++) for (int x = 0; x < 4; x++)"
                    + " c += texture2D(s, uv + step * (vec2(x, y) - 1.5) / 4.).rgb; gl_FragColor = vec4(c / 16., 1.); }");
            blurrer = program(vertex, head + "uniform sampler2D s; void main() { vec3 c = vec3(0.); float w = 0.;"
                    + " for (int i = -5; i <= 5; i++) { float k = exp(-float(i * i) / 9.); c += texture2D(s, uv + step * float(i)).rgb * k; w += k; }"
                    + " float n = fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453);"     // against bands
                    + " gl_FragColor = vec4(c / w * light + (n - .5) / 255., 1.); }");
            corners.put(new float[] {-1, -1, 1, -1, -1, 1, 1, 1}).position(0);
            GLES20.glEnableVertexAttribArray(0);
            GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, corners);
            GLES20.glGenTextures(1, n, 0);
            texture = n[0];
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture);
            for (int f : new int[] {GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER})
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, f, GLES20.GL_LINEAR);
            for (int f : new int[] {GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T})
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, f, GLES20.GL_CLAMP_TO_EDGE);
            picture = new SurfaceTexture(texture);
            GLES20.glGenTextures(2, soft, 0);
            GLES20.glGenFramebuffers(2, softTarget, 0);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
            for (int i = 0; i < 2; i++) {
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, soft[i]);
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, SOFT_WIDTH, SOFT_HEIGHT, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
                for (int f : new int[] {GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER})
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, f, GLES20.GL_LINEAR);
                for (int f : new int[] {GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T})
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, f, GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, softTarget[i]);
                GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, soft[i], 0);
            }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            picture.setDefaultBufferSize(fullWidth, fullHeight);
            picture.setOnFrameAvailableListener(p -> frame(), thread);
            surface = new Surface(picture);
        }

        private int program(String vertex, String fragment) {
            int[] good = new int[1];
            int made = GLES20.glCreateProgram();
            for (int i = 0; i < 2; i++) {
                int s = GLES20.glCreateShader(i == 0 ? GLES20.GL_VERTEX_SHADER : GLES20.GL_FRAGMENT_SHADER);
                GLES20.glShaderSource(s, i == 0 ? vertex : fragment);
                GLES20.glCompileShader(s);
                GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, good, 0);
                if (good[0] == 0) Log.e(TAG, "shader: " + GLES20.glGetShaderInfoLog(s));
                GLES20.glAttachShader(made, s);
            }
            GLES20.glBindAttribLocation(made, 0, "p");
            GLES20.glLinkProgram(made);
            return made;
        }

        /** A part of a picture (in its pixels, from below as GL counts) over the whole of where is drawn now. */
        private void quad(int with, int unit, float x0, float y0, float x1, float y1, float w, float h, float light, float stepX, float stepY) {
            GLES20.glUseProgram(with);
            GLES20.glUniform1i(GLES20.glGetUniformLocation(with, "s"), unit);
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(with, "m"), 1, false, unit == 0 ? matrix : PLAIN, 0);
            // half a pixel in: beside it is what another picture left there
            float in = unit == 0 ? .5f : 0;
            GLES20.glUniform4f(GLES20.glGetUniformLocation(with, "part"), (x0 + in) / w, (y0 + in) / h, (x1 - in) / w, (y1 - in) / h);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(with, "light"), light);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(with, "step"), stepX, stepY);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        }

        private static final float[] PLAIN = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};

        /** The menus' picture, small and blurred, for the lower screen. */
        private void soften() {
            GLES20.glViewport(0, 0, SOFT_WIDTH, SOFT_HEIGHT);
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, softTarget[0]);
            quad(softener, 0, 0, 0, menuWidth, menuHeight, fullWidth, fullHeight, 1,
                    (float) menuWidth / fullWidth / SOFT_WIDTH, (float) menuHeight / fullHeight / SOFT_HEIGHT);
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, softTarget[1]);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, soft[0]);
            quad(blurrer, 1, 0, 0, 1, 1, 1, 1, 1, 1f / SOFT_WIDTH, 0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, soft[1]);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        }

        private void frame() {
            EGL14.eglMakeCurrent(display, none, none, context);
            picture.updateTexImage();
            picture.getTransformMatrix(matrix);
            if (menuWidth > 0) {
                int what = (int) (picture.getTimestamp() & 15);       // as native/dual.c gives it
                spread = (what & 1) != 0;
                dark += ((what & 2) != 0 ? 1 : 0) - dark > 0 ? Math.min(.1f, 1 - dark) : (what & 2) != 0 ? 0 : -Math.min(.1f, dark);
            }
            drawn = true;
            // the lower one first: the upper one's swap waits for the screen, and so sets the game's pace
            draw(1);
            draw(0);
        }

        private void draw(int i) {
            if (windows[i] == null || !drawn) return;
            if (!EGL14.eglMakeCurrent(display, windows[i], windows[i], context)) return;
            EGL14.eglSwapInterval(display, i == 0 ? 1 : 0);
            if (i == 1 && !spread) soften();
            GLES20.glViewport(0, 0, sizes[i][0], sizes[i][1]);
            if (i == 0 && spread) quad(program, 0, 0, height - top, width, height, fullWidth, fullHeight, 1, 0, 0);
            else if (i == 0) quad(program, 0, 0, 0, menuWidth, menuHeight, fullWidth, fullHeight, 1, 0, 0);
            else if (spread) quad(program, 0, 0, 0, width, height - top, fullWidth, fullHeight, 1 - .6f * dark, 0, 0);
            else quad(blurrer, 1, 0, 0, 1, 1, 1, 1, .7f, 0, .9f / SOFT_HEIGHT);
            EGL14.eglSwapBuffers(display, windows[i]);
        }
    }
}
