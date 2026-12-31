/*
 * xArt Sh 1.11 — avatar/photo data policy shared by AvatarReceiver and the
 * Shad adapter.
 *
 * Purpose: decide, from a Telegram X / TDLib photo record, whether there is a
 * REAL picture to load or whether the UI must use the generated placeholder.
 * Kept as pure Java (no Android imports) so it is covered by JVM unit tests.
 *
 * Background (device crash, build 121/123): ShadSlot used to fabricate
 * `ChatPhotoInfo(empty, empty, Minithumbnail(0,0,null))` for every chat. A
 * non-null Minithumbnail with a null `data` array reached ImageFileLocal and
 * `jpeg.length` threw `NullPointerException: Attempt to get length of null array`
 * on the main thread. This class encodes the contract that prevents a "photo"
 * with no usable data from ever being treated as a picture.
 */
package org.thunderdog.challegram.loader;

import androidx.annotation.Nullable;

import org.drinkless.tdlib.TdApi;

public final class AvatarPhotoPolicy {
  private AvatarPhotoPolicy () { }

  /** True when [file] carries something real: a local path, a remote id, or a positive size. */
  public static boolean hasRealFile (@Nullable TdApi.File file) {
    if (file == null) {
      return false;
    }
    if (file.local != null && file.local.path != null && !file.local.path.isEmpty()) {
      return true;
    }
    if (file.remote != null && file.remote.id != null && !file.remote.id.isEmpty()) {
      return true;
    }
    return file.size > 0;
  }

  /** True when the minithumbnail actually holds JPEG bytes. */
  public static boolean hasMiniBytes (@Nullable TdApi.Minithumbnail mini) {
    return mini != null && mini.data != null && mini.data.length > 0;
  }

  /** A user profile photo is usable only if at least one variant is a real file or mini bytes exist. */
  public static boolean hasPhotoFile (@Nullable TdApi.ProfilePhoto photo) {
    return photo != null && (hasRealFile(photo.small) || hasRealFile(photo.big) || hasMiniBytes(photo.minithumbnail));
  }

  /** Same contract for a chat photo. */
  public static boolean hasPhotoFile (@Nullable TdApi.ChatPhotoInfo photo) {
    return photo != null && (hasRealFile(photo.small) || hasRealFile(photo.big) || hasMiniBytes(photo.minithumbnail));
  }
}
