/*
 * xArt Sh 1.11 — unit tests for the avatar data policy that decides between a
 * real photo and Telegram X's generated placeholder.
 *
 * Scenarios from the bug report are expressed against TdApi photo records:
 *  - chat WITHOUT a profile photo (Shad returns no avatarUrl);
 *  - chat WITH a photo but WITHOUT a minithumbnail;
 *  - chat with an EMPTY / NULL minithumbnail;
 *  - chat with a remote file and no local file;
 *  - chat with a valid profile photo;
 *  - multiple chats with mixed states.
 */
package org.thunderdog.challegram.loader;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.drinkless.tdlib.TdApi;
import org.junit.Test;

public class AvatarPhotoPolicyTest {

  private static TdApi.File emptyFile () {
    return new TdApi.File(0, 0, 0,
      new TdApi.LocalFile("", false, false, false, false, 0, 0, 0),
      new TdApi.RemoteFile("", "", false, false, 0));
  }

  private static TdApi.File remoteFile (long size) {
    return new TdApi.File(7, size, size,
      new TdApi.LocalFile("", true, false, false, false, 0, 0, 0),
      new TdApi.RemoteFile("https://cdn.example/a.jpg", "", false, false, size));
  }

  private static TdApi.File localFile (String path) {
    return new TdApi.File(8, 10, 10,
      new TdApi.LocalFile(path, true, true, false, true, 0, 10, 10),
      new TdApi.RemoteFile("", "", false, false, 10));
  }

  private static TdApi.ChatPhotoInfo info (TdApi.File small, TdApi.File big, TdApi.Minithumbnail mini) {
    return new TdApi.ChatPhotoInfo(small, big, mini, false, false);
  }

  // --- the exact fabricated record ShadSlot used to emit -------------------
  @Test
  public void fabricatedNullDataMinithumbnailIsNotAPhoto () {
    TdApi.ChatPhotoInfo fabricated = info(emptyFile(), emptyFile(), new TdApi.Minithumbnail(0, 0, null));
    assertFalse("must resolve to the placeholder, not to an image request",
      AvatarPhotoPolicy.hasPhotoFile(fabricated));
  }

  @Test
  public void nullMinithumbnailAndEmptyFilesIsNotAPhoto () {
    assertFalse(AvatarPhotoPolicy.hasPhotoFile(info(emptyFile(), emptyFile(), null)));
  }

  @Test
  public void emptyMinithumbnailBytesIsNotAPhoto () {
    assertFalse(AvatarPhotoPolicy.hasPhotoFile(info(emptyFile(), emptyFile(), new TdApi.Minithumbnail(0, 0, new byte[0]))));
  }

  @Test
  public void chatWithoutPhotoIsPlaceholder () {
    assertFalse(AvatarPhotoPolicy.hasPhotoFile((TdApi.ChatPhotoInfo) null));
  }

  // --- real photos --------------------------------------------------------
  @Test
  public void photoWithoutMinithumbnailButWithRemoteFileIsUsable () {
    assertTrue(AvatarPhotoPolicy.hasPhotoFile(info(remoteFile(1024), null, null)));
  }

  @Test
  public void photoWithOnlyMiniBytesIsUsable () {
    assertTrue(AvatarPhotoPolicy.hasPhotoFile(info(emptyFile(), emptyFile(), new TdApi.Minithumbnail(20, 20, new byte[] { 1, 2, 3 }))));
  }

  @Test
  public void photoWithLocalFileIsUsable () {
    assertTrue(AvatarPhotoPolicy.hasPhotoFile(info(null, localFile("/data/cache/a.jpg"), null)));
  }

  @Test
  public void mixedChatListStatesDoNotThrowOrDropRealPhotos () {
    boolean[] expected = { false, true, false, true, false, true };
    TdApi.ChatPhotoInfo[] photos = {
      info(emptyFile(), emptyFile(), new TdApi.Minithumbnail(0, 0, null)),        // fabricated
      info(remoteFile(2048), null, null),                                          // real remote
      null,                                                                        // no photo
      info(remoteFile(0), null, null),                                             // remote id present
      info(emptyFile(), emptyFile(), new TdApi.Minithumbnail(1, 1, new byte[0])),   // empty mini
      info(null, null, new TdApi.Minithumbnail(1, 1, new byte[] { 9 }))            // mini only
    };
    for (int i = 0; i < photos.length; i++) {
      // must not throw for any element
      boolean actual = AvatarPhotoPolicy.hasPhotoFile(photos[i]);
      org.junit.Assert.assertEquals("index " + i, expected[i], actual);
    }
  }

  @Test
  public void profilePhotoUsesTheSameContract () {
    TdApi.ProfilePhoto none = new TdApi.ProfilePhoto(0, emptyFile(), emptyFile(), new TdApi.Minithumbnail(0, 0, null), false, false);
    assertFalse(AvatarPhotoPolicy.hasPhotoFile(none));
    TdApi.ProfilePhoto real = new TdApi.ProfilePhoto(1, remoteFile(4096), remoteFile(4096), null, false, false);
    assertTrue(AvatarPhotoPolicy.hasPhotoFile(real));
  }
}
