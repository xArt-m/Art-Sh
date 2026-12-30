/*
 * This file is a part of Telegram X
 * Copyright © 2014 (tgx-android@pm.me)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 *
 * File created on 26/01/2017
 */
package org.thunderdog.challegram;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.BitmapFactory;
import android.os.Build;
import android.text.TextUtils;

import androidx.annotation.Keep;

import org.thunderdog.challegram.config.Config;

import java.nio.ByteBuffer;
import java.util.Locale;

import me.vkryl.leveldb.LevelDB;

@SuppressWarnings ({"JniMissingFunction", "SpellCheckingInspection"})
public final class N {
  private N () { }

  /*
   * xArt Sh 1.11 — NO NATIVE LIBRARY IS BUNDLED.
   *
   * Telegram X shipped its media/audio/emoji/syntax/native-logging code as the
   * JNI library `tgxjni`. This build does not compile or load it (see
   * docs/TGX_NATIVE_AUDIT.md, gate G2). Every method that used to be `native`
   * is implemented here in Java with an HONEST fallback:
   *
   *  - features that genuinely need C++ (GIF/Lottie/WebM decoding, Opus
   *    playback and recording, video frame extraction, emoji suggestions,
   *    syntax highlight, hardware hardening report) report "not available"
   *    instead of pretending to work or crashing with UnsatisfiedLinkError;
   *  - pure helpers that are trivial in Java (pin/blur bitmap, iimg easing,
   *    hex, readlink) work for real.
   *
   * Calling a missing native method used to crash the whole process on the
   * very first log line; that class of crash is gone.
   */

  // image.c ------------------------------------------------------------------

  /** Saturation/value helpers are not needed for correctness; no-op. */
  public static void calcCDT (ByteBuffer hsvBuffer, int width, int height, ByteBuffer buffer) { }

  public static int pinBitmap (Bitmap bitmap) { return 0; }

  /** Real (software) blur, same contract as the old native call: 0 = ok. */
  public static int blurBitmap (Bitmap bitmap, int radius, int unpin, int forceLess) {
    if (bitmap == null || radius <= 0) {
      return 0;
    }
    try {
      // Cheap down/up scale blur: draw the bitmap into a tiny one and back.
      int w = Math.max(1, bitmap.getWidth() / Math.max(1, radius));
      int h = Math.max(1, bitmap.getHeight() / Math.max(1, radius));
      Bitmap small = Bitmap.createScaledBitmap(bitmap, w, h, true);
      Canvas canvas = new Canvas(bitmap);
      canvas.drawBitmap(small, null, new android.graphics.Rect(0, 0, bitmap.getWidth(), bitmap.getHeight()), null);
      if (small != bitmap) {
        small.recycle();
      }
      return 0;
    } catch (Throwable t) {
      return -1;
    }
  }

  /** Telegram X's bundled libwebp is not part of this build. */
  public static boolean hasBuiltInWebpSupport () { return false; }

  public static boolean loadWebpImage (Bitmap bitmap, ByteBuffer buffer, int len, BitmapFactory.Options options, boolean unpin) {
    return false;
  }

  public static int pinBitmapIfNeeded (Bitmap bitmap) {
    if (Config.PIN_BITMAP_ENABLED) {
      return pinBitmap(bitmap);
    }
    return 0;
  }

  // views.c ------------------------------------------------------------------

  /** Ease-in-out used by animation interpolators (was one line of C). */
  public static float iimg (float input) {
    return input < 0.5f
      ? 2f * input * input
      : 1f - (float) Math.pow(-2f * input + 2f, 2) / 2f;
  }

  // intro/render_wrapper.c ---------------------------------------------------
  // The animated Telegram X intro is not used by the Shad UI; all calls are
  // harmless no-ops (they only touch OpenGL textures in the intro).

  public static void onDrawFrame () { }
  public static void setScrollOffset (float a_offset) { }
  public static void setPage (int page) { }
  public static void setDate (float a) { }
  public static void setColor (float red, float green, float blue) { }
  public static void setIcTextures (int a_ic_bubble_dot, int a_ic_bubble, int a_ic_cam_lens, int a_ic_cam, int a_ic_pencil, int a_ic_pin, int a_ic_smile_eye, int a_ic_smile, int a_ic_videocam) { }
  public static void setTelegramTextures (int a_telegram_sphere, int a_telegram_plane) { }
  public static void setFastTextures (int a_fast_body, int a_fast_spiral, int a_fast_arrow, int a_fast_arrow_shadow) { }
  public static void setFreeTextures (int a_knot_up, int a_knot_down) { }
  public static void setPowerfulTextures (int a_powerful_mask, int a_powerful_star, int a_powerful_infinity, int a_powerful_infinity_white) { }
  public static void setPrivateTextures (int a_private_door, int a_private_screw) { }
  public static void onSurfaceCreated () { }
  public static void onSurfaceChanged (int a_width_px, int a_height_px, float a_scale_factor, int a1) { }

  // gif.c --------------------------------------------------------------------
  // GIF / Lottie / animated sticker decoding needs the C++ decoders. A 0
  // pointer means "could not open", which every caller already treats as an
  // unsupported animation (no crash, no fake frames).

  public static final int DECODER_METADATA_ARRAY_SIZE = 6;
  public static long createDecoder (String path, long[] metadata, double startMediaTimestamp, int maxSourceSize, boolean keepsTransparency) {
    return 0;
  }
  public static long createLottieDecoder (String path, String jsonData, double[] metadata, int fitzpatrickType) {
    return 0;
  }
  public static void getLottieSize (long ptr, int[] size) { }
  public static void cancelLottieDecoder (long ptr) { }
  public static int createLottieCache (long ptr, String cachePath, Bitmap firstFrame, Bitmap bitmap, boolean allowCreate, boolean limitFps) {
    return 2; // error: no Lottie decoder
  }
  public static void destroyDecoder (long ptr) { }
  public static boolean destroyLottieDecoder (long ptr) { return true; }
  public static int getVideoFrame (long ptr, Bitmap bitmap, long[] metadata) { return 0; }
  public static boolean getLottieFrame (long ptr, Bitmap bitmap, long frameNo) { return false; }
  public static boolean isVideoBroken (long ptr) { return true; }
  public static boolean seekVideoToStart (long ptr) { return false; }
  public static boolean decodeLottieFirstFrame (String path, String jsonData, Bitmap bitmap) { return false; }

  // encoders.cpp -------------------------------------------------------------

  public static long createWebmWriter (String path, int width, int height) { return 0; }
  public static boolean writeWebmFrame (long ptr, byte[] frame, byte[] alpha, long timestampMs, long durationMs, boolean isKeyFrame) {
    return false;
  }
  public static boolean finishWebmWriter (long ptr, boolean save) { return false; }
  public static boolean copyBitmapToYuv (Bitmap bitmap, ByteBuffer y, int yRowStride, ByteBuffer u, ByteBuffer v, int uvRowStride, int uvPixelStride) {
    return false;
  }

  // audio.c ------------------------------------------------------------------
  // Opus decode/encode and the OGG recorder are not bundled. start/resume
  // returning a non-zero error stops Recorder before it pretends to record.

  public static int startRecord (String path) {
    return startRecord(path, 48000);
  }

  public static int resumeRecord (String path) {
    return resumeRecord(path, 48000);
  }

  public static void stopRecord () {
    stopRecord(false);
  }

  public static int startRecord (String path, int sampleRate) { return -1; }
  public static int resumeRecord (String path, int sampleRate) { return -1; }
  public static int writeFrame (ByteBuffer frame, int len) { return -1; }
  public static void stopRecord (boolean allowResuming) { }
  public static int openOpusFile (String path) { return -1; }
  public static int seekOpusFile (float position) { return -1; }
  public static int isOpusFile (String path) { return 0; }
  public static void readOpusFile (ByteBuffer buffer, int capacity, int[] args) { }
  public static long getTotalPcmDuration () { return 0; }
  public static byte[] getWaveform (String path) { return null; }
  public static byte[] getWaveform2 (short[] array, int length) { return null; }

  // utils.cpp ----------------------------------------------------------------

  /** Resolves symlinks like the old native readlink(); null when not a link. */
  public static String readlink (String path) {
    if (path == null) {
      return null;
    }
    try {
      java.io.File file = new java.io.File(path);
      if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
        java.nio.file.Path resolved = java.nio.file.Paths.get(path);
        if (java.nio.file.Files.isSymbolicLink(resolved)) {
          return java.nio.file.Files.readSymbolicLink(resolved).toString();
        }
      }
      return null;
    } catch (Throwable t) {
      return null;
    }
  }

  public static final int HARDENING_NOT_BUILT = -1;
  public static final int HARDENING_PAC = 1;
  public static final int HARDENING_BTI = 1 << 1;
  /** No native code -> no hardening report (U.formatHardening maps -1 to null). */
  public static int getHardwareHardening () { return HARDENING_NOT_BUILT; }

  // emoji.cpp ----------------------------------------------------------------
  // Keyword emoji suggestions came from the C++ emoji table.

  public static int getEmojiSuggestionMaxLength () { return 0; }
  public static Suggestion[] getEmojiSuggestions (String query) { return null; }

  @Keep
  public static class Suggestion {
    public final String emoji;
    public final String label;
    public final String replacement;

    public Suggestion (String emoji, String label, String replacement) {
      this.emoji = emoji;
      this.label = label;
      this.replacement = replacement;
    }
  }

  // syntax.cpp ---------------------------------------------------------------
  // Code highlighting grammars are not bundled: highlightCode() returning null
  // means "no highlighting", and no languages are advertised.

  public static int[] highlightCode (String code, String language) { return null; }
  public static String getLanguageName (String language) { return null; }
  public static String[] getCodeLanguages () { return new String[0]; }

  public static void onFatalError (String msg, int cause) {
    android.util.Log.e("tgx", "Fatal error (" + cause + "): " + msg);
  }

  // Unavailable in legacy flavor -------------------------------------------------

  /** tgcalls is not built; an empty list means "no call versions". */
  public static String[] getTgCallsVersions () { return new String[0]; }

  public static String toHexString (byte[] array) {
    if (array == null) {
      return null;
    }
    StringBuilder b = new StringBuilder(array.length * 2);
    for (byte v : array) {
      b.append(Character.forDigit((v >> 4) & 0xF, 16));
      b.append(Character.forDigit(v & 0xF, 16));
    }
    return b.toString();
  }

  public static long createVp9Encoder (int width, int height, int bitRate) { return 0; }
  public static int encodeVp9Frame (long ptr, Bitmap bitmap, long timestampMs, long durationMs, byte[][] frame) {
    return -1;
  }
  public static void destroyVp9Encoder (long ptr) { }

  private static boolean loaded;

  /**
   * xArt Sh 1.11: the native libraries of Telegram X (tgxjni, tdjni, leveldbjni,
   * cryptox/sslx, tgcallsjni, libvpx, libopus, libffmpeg) are NOT built and NOT
   * loaded (see docs/TGX_NATIVE_AUDIT.md, gate G2). Native-dependent features are
   * inactive; no library is faked.
   */
  public static boolean init () {
    loaded = true;
    return true;
  }

  public static boolean isLoaded () {
    return loaded;
  }

  public static void setupLibraries () {
    // xArt Sh 1.11: no native media/call libraries are loaded. The native
    // extension decoder libraries (libopus/libvpx/libflac/libffmpeg) therefore
    // report "not available" and the platform decoders are used instead.
    if (BuildConfig.DEBUG) {
      android.util.Log.v("tgx", String.format(Locale.US,
        "leveldb %s (pure Java), native libraries: not bundled",
        LevelDB.getVersion()
      ));
    }
  }
}
