/*
 * xArt Sh 1.11 — regression tests for the chat-list avatar crash.
 *
 * Crash (device logcat, build 121/123):
 *   java.lang.NullPointerException: Attempt to get length of null array
 *     at org.thunderdog.challegram.loader.ImageFileLocal.<init>(ImageFileLocal.java:52)
 *     ... AvatarReceiver.loadMinithumbnail -> requestPhoto -> requestResources
 *     ... ChatView.setChat -> ChatsAdapter.onBindViewHolder
 *
 * Contract under test:
 *  1. A null / empty byte[] or a TdApi.Minithumbnail with null/empty data must
 *     never throw and must produce an *empty* (unloadable) ImageFileLocal.
 *  2. Real bytes still produce a usable cache path.
 *  3. ImageFileLocal.hasData() mirrors that contract.
 */
package org.thunderdog.challegram.loader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.drinkless.tdlib.TdApi;
import org.junit.Test;

public class ImageFileLocalTest {

  private static TdApi.Minithumbnail mini (int w, int h, byte[] data) {
    return new TdApi.Minithumbnail(w, h, data);
  }

  @Test
  public void nullMinithumbnailDoesNotThrow () {
    ImageFileLocal file = new ImageFileLocal((TdApi.Minithumbnail) null);
    assertNotNull(file);
    assertTrue("a null minithumbnail must be reported as empty", file.isEmpty());
    assertNull("no bytes may be invented", file.getBytes());
    assertEquals("no cache path may be invented", "", file.getPath());
  }

  @Test
  public void minithumbnailWithNullDataDoesNotThrow () {
    // This is EXACTLY what crashed the chat list on device (ShadSlot used to
    // build `TdApi.Minithumbnail(0, 0, null)` for every chat).
    ImageFileLocal file = new ImageFileLocal(mini(0, 0, null));
    assertTrue(file.isEmpty());
    assertNull(file.getBytes());
  }

  @Test
  public void minithumbnailWithEmptyDataDoesNotThrow () {
    ImageFileLocal file = new ImageFileLocal(mini(0, 0, new byte[0]));
    assertTrue(file.isEmpty());
    assertNull(file.getBytes());
  }

  @Test
  public void nullByteArrayDoesNotThrow () {
    ImageFileLocal file = new ImageFileLocal((byte[]) null, false);
    assertTrue(file.isEmpty());
    assertNull(file.getBytes());
  }

  @Test
  public void emptyByteArrayDoesNotThrow () {
    ImageFileLocal file = new ImageFileLocal(new byte[0], true);
    assertTrue(file.isEmpty());
    assertNull(file.getBytes());
  }

  @Test
  public void realBytesProduceAUsableCachePath () {
    byte[] jpeg = new byte[] { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2, 3, 4 };
    ImageFileLocal file = new ImageFileLocal(jpeg, false);
    assertFalse(file.isEmpty());
    assertNotNull(file.getBytes());
    assertEquals(jpeg.length, file.getBytes().length);
    assertTrue("cache path must be a non-empty key", file.getPath() != null && !file.getPath().isEmpty());
    // getId() must be well-defined for the image cache (path.hashCode()).
    file.getId();
  }

  @Test
  public void realBytesWithNoBlurGetTheNoBlurSuffix () {
    byte[] jpeg = new byte[] { 1, 2, 3 };
    ImageFileLocal plain = new ImageFileLocal(jpeg, false);
    ImageFileLocal noBlur = new ImageFileLocal(jpeg, true);
    assertEquals(plain.getPath() + "_noblur", noBlur.getPath());
  }

  @Test
  public void hasDataContract () {
    assertFalse(ImageFileLocal.hasData(null));
    assertFalse(ImageFileLocal.hasData(mini(0, 0, null)));
    assertFalse(ImageFileLocal.hasData(mini(0, 0, new byte[0])));
    assertTrue(ImageFileLocal.hasData(mini(1, 1, new byte[] { 1 })));
  }

  @Test
  public void emptyFilesHaveAWellDefinedIdAndKey () {
    ImageFileLocal a = new ImageFileLocal(mini(0, 0, null));
    ImageFileLocal b = new ImageFileLocal(mini(0, 0, new byte[0]));
    // Must not throw: the image cache keys on getId()/buildImageKey().
    assertEquals(a.getId(), b.getId());
  }

  @Test
  public void stringPathConstructorStillWorks () {
    ImageFileLocal file = new ImageFileLocal("/tmp/does-not-exist.jpg");
    assertFalse("a path is not 'empty'", file.isEmpty());
    assertEquals("/tmp/does-not-exist.jpg", file.getPath());
  }
}
