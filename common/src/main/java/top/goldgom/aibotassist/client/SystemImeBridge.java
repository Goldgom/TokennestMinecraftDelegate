package top.goldgom.aibotassist.client;

import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import java.util.*;
import org.lwjgl.glfw.GLFWNativeWin32;

/**
 * Safe native bridge to the host OS Input Method Manager (Win32 IMM32 on Windows, graceful no-op elsewhere).
 *
 * Responsibilities:
 * 1. Detach OS IME context during gameplay (so WASD never triggers Pinyin), in ASCII/password fields,
 *    and while using the built-in lightweight Pinyin IME (preventing double popups or swallowed keys).
 * 2. When System IME mode is selected, restore OS IME context, sync the native candidate window position
 *    to the exact in-game EditBox caret pixel coordinates, and detect active native composition
 *    so the game can yield presentation and keys to the native IME.
 */
public final class SystemImeBridge {
    public record NativeSnapshot(boolean composing) {
        static final NativeSnapshot ACTIVE = new NativeSnapshot(true);
        public static final NativeSnapshot EMPTY = new NativeSnapshot(false);
    }

    private static final int IACE_DEFAULT = 0x0010;
    private static final int CFS_POINT = 0x0002;
    private static final int CFS_CANDIDATEPOS = 0x0040;
    private static final int CFS_EXCLUDE = 0x0080;
    private static final int GCS_COMPSTR = 0x0008;
    private static final int NI_COMPOSITIONSTR = 0x0015;
    private static final int CPS_CANCEL = 0x0004;

    private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
    private static final Imm32 IMM32 = loadImm32();

    private static long lastGlfwWindow;
    private static Boolean lastEnabledState;
    private static int lastSyncX = -1, lastSyncY = -1;

    private SystemImeBridge() {}

    public interface Imm32 extends Library {
        Pointer ImmGetContext(Pointer hWnd);
        boolean ImmReleaseContext(Pointer hWnd, Pointer hIMC);
        boolean ImmAssociateContextEx(Pointer hWnd, Pointer hIMC, int dwFlags);
        boolean ImmGetOpenStatus(Pointer hIMC);
        boolean ImmSetCompositionWindow(Pointer hIMC, COMPOSITIONFORM lpCompForm);
        boolean ImmSetCandidateWindow(Pointer hIMC, CANDIDATEFORM lpCandidate);
        int ImmGetCompositionStringW(Pointer hIMC, int dwIndex, Pointer lpBuf, int dwBufLen);
        int ImmGetCandidateListW(Pointer hIMC, int deIndex, Pointer lpCandList, int dwBufLen);
        boolean ImmNotifyIME(Pointer hIMC, int dwAction, int dwIndex, int dwValue);
    }

    @Structure.FieldOrder({"x", "y"})
    public static class POINT extends Structure {
        public int x;
        public int y;
    }

    @Structure.FieldOrder({"left", "top", "right", "bottom"})
    public static class RECT extends Structure {
        public int left;
        public int top;
        public int right;
        public int bottom;
    }

    @Structure.FieldOrder({"dwStyle", "ptCurrentPos", "rcArea"})
    public static class COMPOSITIONFORM extends Structure {
        public int dwStyle;
        public POINT ptCurrentPos = new POINT();
        public RECT rcArea = new RECT();
    }

    @Structure.FieldOrder({"dwIndex", "dwStyle", "ptCurrentPos", "rcArea"})
    public static class CANDIDATEFORM extends Structure {
        public int dwIndex;
        public int dwStyle;
        public POINT ptCurrentPos = new POINT();
        public RECT rcArea = new RECT();
    }

    private static Imm32 loadImm32() {
        if (!WINDOWS) return null;
        try {
            return Native.load("imm32", Imm32.class);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static boolean isSupported() {
        return IMM32 != null;
    }

    private static Pointer hwndOf(long glfwWindow) {
        if (IMM32 == null || glfwWindow == 0L) return null;
        try {
            long rawHwnd = GLFWNativeWin32.glfwGetWin32Window(glfwWindow);
            return rawHwnd == 0L ? null : new Pointer(rawHwnd);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Enables or detaches the OS IME context on the Minecraft GLFW window (cached to avoid redundant Win32 calls). */
    public static void setNativeImeEnabled(long glfwWindow, boolean enabled) {
        if (IMM32 == null || glfwWindow == 0L) return;
        if (lastGlfwWindow == glfwWindow && Objects.equals(lastEnabledState, enabled)) return;
        Pointer hwnd = hwndOf(glfwWindow);
        if (hwnd == null) return;
        try {
            if (enabled) {
                IMM32.ImmAssociateContextEx(hwnd, null, IACE_DEFAULT);
            } else {
                Pointer himc = IMM32.ImmGetContext(hwnd);
                if (himc != null) {
                    try {
                        IMM32.ImmNotifyIME(himc, NI_COMPOSITIONSTR, CPS_CANCEL, 0);
                    } finally {
                        IMM32.ImmReleaseContext(hwnd, himc);
                    }
                }
                IMM32.ImmAssociateContextEx(hwnd, null, 0);
                lastSyncX = -1;
                lastSyncY = -1;
            }
            lastGlfwWindow = glfwWindow;
            lastEnabledState = enabled;
        } catch (Throwable ignored) {
        }
    }

    /** Cancels any active OS IME preedit string without detaching the context. */
    public static void cancelComposition(long glfwWindow) {
        Pointer hwnd = hwndOf(glfwWindow);
        if (hwnd == null) return;
        try {
            Pointer himc = IMM32.ImmGetContext(hwnd);
            if (himc != null) {
                try {
                    IMM32.ImmNotifyIME(himc, NI_COMPOSITIONSTR, CPS_CANCEL, 0);
                } finally {
                    IMM32.ImmReleaseContext(hwnd, himc);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Updates the native OS IME candidate window anchor to the focused EditBox caret (in physical window pixels)
     * and checks whether the native IME owns the current composition.
     */
    public static NativeSnapshot syncCursorAndPoll(long glfwWindow, int pixelX, int pixelY, int pixelLineHeight) {
        Pointer hwnd = hwndOf(glfwWindow);
        if (hwnd == null) return NativeSnapshot.EMPTY;
        try {
            Pointer himc = IMM32.ImmGetContext(hwnd);
            if (himc == null) return NativeSnapshot.EMPTY;
            try {
                int safeX = Math.max(0, pixelX);
                int safeY = Math.max(0, pixelY);
                int safeH = Math.max(12, pixelLineHeight);
                if (safeX != lastSyncX || safeY != lastSyncY) {
                    COMPOSITIONFORM cf = new COMPOSITIONFORM();
                    cf.dwStyle = CFS_POINT;
                    cf.ptCurrentPos.x = safeX;
                    cf.ptCurrentPos.y = safeY;
                    IMM32.ImmSetCompositionWindow(himc, cf);

                    CANDIDATEFORM cand = new CANDIDATEFORM();
                    cand.dwIndex = 0;
                    cand.dwStyle = CFS_EXCLUDE;
                    cand.ptCurrentPos.x = safeX;
                    cand.ptCurrentPos.y = safeY + safeH + 2;
                    cand.rcArea.left = safeX;
                    cand.rcArea.top = safeY;
                    cand.rcArea.right = safeX + 4;
                    cand.rcArea.bottom = safeY + safeH + 2;
                    IMM32.ImmSetCandidateWindow(himc, cand);

                    lastSyncX = safeX;
                    lastSyncY = safeY;
                }

                return activeComposition(himc) ? NativeSnapshot.ACTIVE : NativeSnapshot.EMPTY;
            } finally {
                IMM32.ImmReleaseContext(hwnd, himc);
            }
        } catch (Throwable ignored) {
            return NativeSnapshot.EMPTY;
        }
    }

    private static boolean activeComposition(Pointer context) {
        return IMM32.ImmGetCompositionStringW(context, GCS_COMPSTR, null, 0) > 0
            || IMM32.ImmGetCandidateListW(context, 0, null, 0) > 24;
    }

    static boolean isComposing(long window) {
        Pointer hwnd = hwndOf(window);
        if (hwnd == null) return false;
        try {
            Pointer context = IMM32.ImmGetContext(hwnd);
            if (context == null) return false;
            try { return activeComposition(context); }
            finally { IMM32.ImmReleaseContext(hwnd, context); }
        } catch (RuntimeException ignored) { return false; }
    }
}
