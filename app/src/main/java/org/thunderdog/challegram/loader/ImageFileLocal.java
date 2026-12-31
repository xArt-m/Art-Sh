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
 * File created on 11/05/2015 at 22:47
 */
package org.thunderdog.challegram.loader;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.U;
import org.thunderdog.challegram.data.TD;

import java.io.File;

public class ImageFileLocal extends ImageFile {
  private static int CURRENT_ID = ImageFile.LOCAL_START_ID;

  private final String path;
  public static TdApi.File newFakeLocalFile (String path, boolean accurateSize) {
    long size = 1;
    if (accurateSize) {
      File storageFile = new File(path);
      if (storageFile.exists()) {
        size = storageFile.length();
      }
    }
    return newFakeLocalFile(path, size);
  }

  public static TdApi.File newFakeLocalFile (String path, long size) {
    return TD.newFile(CURRENT_ID--, Integer.toString(CURRENT_ID), path, size);
  }

  public ImageFileLocal (String path) {
    super(null, newFakeLocalFile(path, false));
    this.path = path;
  }

  public ImageFileLocal (TdApi.Minithumbnail minithumbnail) {
    this(minithumbnail != null ? minithumbnail.data : null, false);
  }

  /**
   * True when [minithumbnail] actually carries JPEG bytes. Telegram X call
   * sites use this instead of a bare `!= null` check: a non-null minithumbnail
   * with null/empty data is not a picture and must not become an ImageFile.
   */
  public static boolean hasData (TdApi.Minithumbnail minithumbnail) {
    return minithumbnail != null && minithumbnail.data != null && minithumbnail.data.length > 0;
  }

  /**
   * Wraps raw JPEG bytes (typically a Telegram X minithumbnail).
   *
   * xArt Sh 1.11: the previous version read `jpeg.length` unconditionally, which
   * threw `NullPointerException: Attempt to get length of null array` whenever a
   * `TdApi.Minithumbnail` carried `data == null` — and it hashed the bytes with
   * `U.sha1(jpeg)` for the cache path, which also fails on null and is
   * meaningless for an empty array.
   *
   * A minithumbnail with no bytes is NOT a picture: instead of inventing a
   * cache key/path for it, the instance becomes a *valid but empty* ImageFile
   * (type `TYPE_LOCAL`, no bytes, empty path) whose {@link #isEmpty()} is
   * `true`. Callers that want to skip loading entirely (e.g. {@link AvatarReceiver})
   * check that flag and fall back to the next real source or the TGX placeholder.
   * No fake image data is created and no exception is swallowed.
   */
  public ImageFileLocal (byte[] jpeg, boolean noBlur) {
    super(null, newFakeLocalFile(null, jpeg != null ? jpeg.length : 0), jpeg);
    if (jpeg == null || jpeg.length == 0) {
      // No bytes → nothing to decode. `ImageFile` already normalised `bytes`
      // to null; keep an honest empty path so `getId()`/`buildImageKey()` are
      // well-defined and `isEmpty()` tells callers to skip this file.
      this.path = "";
      if (noBlur) {
        setNoBlur();
      }
      return;
    }
    String fakePath = U.base64(U.sha1(jpeg));
    this.path = noBlur ? fakePath + "_noblur" : fakePath;
    if (noBlur) {
      setNoBlur();
    }
  }

  public ImageFileLocal (ImageFileLocal copy) {
    super(null, copy.file, copy.bytes);
    this.path = copy.path;
  }

  /**
   * True when this local file carries no usable bytes (null/empty
   * minithumbnail, or an empty path). Callers must not hand it to the decoder
   * and should fall back to a real source or the standard placeholder.
   */
  public boolean isEmpty () {
    return (bytes == null || bytes.length == 0) && (path == null || path.isEmpty());
  }

  @Override
  public int getId () {
    return path.hashCode();
  }

  @Override
  public boolean isProbablyRotated () {
    return true;
  }

  public String getPath () {
    return path;
  }

  @Override
  protected String buildImageKey () {
    return (needDecodeSquare() ? path + "?square" : path) + "_" + getSize();
  }

  @Override
  public byte getType () {
    return TYPE_LOCAL;
  }

}
