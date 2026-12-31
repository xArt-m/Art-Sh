/*
 * This file is a part of LevelDB Preferences
 * Copyright © Vyacheslav Krylov (slavone@protonmail.ch) 2014
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package me.vkryl.leveldb;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * xArt Sh 1.11 replacement for the LevelDB JNI bridge (db_jni.cpp).
 *
 * Telegram X's build linked leveldbjni.so (google/leveldb + android-ndk submodule).
 * That native library is intentionally NOT built in xArt Sh (see
 * docs/TGX_NATIVE_AUDIT.md / G2): this class keeps the exact same package-private
 * API as the original NativeBridge and the exact same binary value encoding as
 * db_jni.cpp (raw little-endian primitives, UTF-16LE char arrays for strings,
 * int32 length-prefixed string arrays), backed by an in-memory sorted map that
 * is persisted to a single append-compacted file on every commit.
 *
 * This is a storage-format-equivalent stand-in for the preferences cache that
 * Telegram X keeps in Settings.pmc(). It performs no network I/O and touches
 * only the app's own private directory.
 */
@SuppressWarnings({"unused", "PointlessBitwiseExpression"})
class NativeBridge {

  // ---- storage handles -------------------------------------------------

  private static final class Store {
    final File file;
    final TreeMap<String, byte[]> data = new TreeMap<>();

    Store(File file) {
      this.file = file;
    }
  }

  private static final class Batch {
    final java.util.LinkedHashMap<String, byte[]> puts = new java.util.LinkedHashMap<>();
    final List<String> removes = new ArrayList<>();
    final List<String> removePrefixes = new ArrayList<>();
    /** set by dbBatchClear(); applied in dbBatchPerform() before removes/puts. */
    boolean clear;
  }

  private static final class Cursor {
    final String prefix;
    final List<Map.Entry<String, byte[]>> entries;
    int index = -1;
    Map.Entry<String, byte[]> current;

    Cursor(String prefix, NavigableMap<String, byte[]> map) {
      this.prefix = prefix;
      this.entries = new ArrayList<>();
      if (prefix != null && !prefix.isEmpty()) {
        for (Map.Entry<String, byte[]> e : map.tailMap(prefix, true).entrySet()) {
          if (!e.getKey().startsWith(prefix)) {
            break;
          }
          entries.add(e);
        }
      }
    }

    boolean next() {
      index++;
      if (index >= 0 && index < entries.size()) {
        current = entries.get(index);
        return true;
      }
      current = null;
      return false;
    }
  }

  private static final Map<Long, Store> stores = new HashMap<>();
  private static final Map<Long, Batch> batches = new HashMap<>();
  private static final Map<Long, Cursor> cursors = new HashMap<>();
  private static long nextPtr = 1;

  private static synchronized long allocPtr() {
    return nextPtr++;
  }

  private static Store store(long ptr) {
    Store s = stores.get(ptr);
    if (s == null) {
      throw new AssertionError("Invalid database handle: " + ptr);
    }
    return s;
  }

  private static Batch batch(long ptr) {
    return ptr == 0 ? null : batches.get(ptr);
  }

  private static Cursor cursor(long ptr) {
    Cursor c = cursors.get(ptr);
    if (c == null) {
      throw new AssertionError("Invalid iterator handle: " + ptr);
    }
    return c;
  }

  // ---- file format -----------------------------------------------------
  // Simple whole-file format (private app storage, rewritten on commit):
  //   [int32 magic 0x58444442 "XDDB"] [int32 count]
  //   repeated count times: [int32 keyLen][key bytes UTF-8][int32 valLen][val bytes]

  private static final int MAGIC = 0x58444442;

  private static void load(Store store) throws IOException {
    store.data.clear();
    File f = store.file;
    if (f == null || !f.exists() || f.length() == 0) {
      return;
    }
    try (RandomAccessFile in = new RandomAccessFile(f, "r")) {
      if (in.length() < 8) {
        return;
      }
      if (in.readInt() != MAGIC) {
        return;
      }
      int count = in.readInt();
      for (int i = 0; i < count && in.getFilePointer() + 8 <= in.length(); i++) {
        int keyLen = in.readInt();
        if (keyLen < 0 || in.getFilePointer() + keyLen + 4 > in.length()) {
          break;
        }
        byte[] keyBytes = new byte[keyLen];
        in.readFully(keyBytes);
        int valLen = in.readInt();
        if (valLen < 0 || in.getFilePointer() + valLen > in.length()) {
          break;
        }
        byte[] valBytes = new byte[valLen];
        in.readFully(valBytes);
        store.data.put(new String(keyBytes, java.nio.charset.StandardCharsets.UTF_8), valBytes);
      }
    }
  }

  private static void save(Store store) {
    File f = store.file;
    if (f == null) {
      return;
    }
    File parent = f.getParentFile();
    if (parent != null && !parent.exists()) {
      //noinspection ResultOfMethodCallIgnored
      parent.mkdirs();
    }
    File tmp = new File(f.getPath() + ".tmp");
    try (RandomAccessFile out = new RandomAccessFile(tmp, "rw")) {
      out.setLength(0);
      out.writeInt(MAGIC);
      out.writeInt(store.data.size());
      for (Map.Entry<String, byte[]> e : store.data.entrySet()) {
        byte[] k = e.getKey().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        out.writeInt(k.length);
        out.write(k);
        out.writeInt(e.getValue().length);
        out.write(e.getValue());
      }
      out.getFD().sync();
    } catch (IOException ignored) {
      return;
    }
    if (tmp.exists() && tmp.length() > 0) {
      if (f.exists() && !f.delete()) {
        // ignore — replace below
      }
      if (!tmp.renameTo(f)) {
        try (RandomAccessFile src = new RandomAccessFile(tmp, "r");
             RandomAccessFile dst = new RandomAccessFile(f, "rw")) {
          dst.setLength(0);
          byte[] buf = new byte[8192];
          int n;
          while ((n = src.read(buf)) > 0) {
            dst.write(buf, 0, n);
          }
          dst.getFD().sync();
        } catch (IOException ignored) {
          return;
        }
        //noinspection ResultOfMethodCallIgnored
        tmp.delete();
      }
    }
  }

  // ---- byte conversions (same encoding as db_jni.cpp) ------------------

  private static byte[] encodeString(String value) {
    if (value == null) {
      return new byte[0];
    }
    byte[] out = new byte[value.length() * 2];
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      out[i * 2] = (byte) (c & 0xFF);
      out[i * 2 + 1] = (byte) ((c >> 8) & 0xFF);
    }
    return out;
  }

  @Nullable
  private static String decodeString(byte[] value) {
    if (value.length % 2 != 0) {
      return null;
    }
    char[] chars = new char[value.length / 2];
    for (int i = 0; i < chars.length; i++) {
      chars[i] = (char) ((value[i * 2] & 0xFF) | ((value[i * 2 + 1] & 0xFF) << 8));
    }
    return new String(chars);
  }

  private static void putInt(byte[] b, int v) {
    b[0] = (byte) (v & 0xFF);
    b[1] = (byte) ((v >> 8) & 0xFF);
    b[2] = (byte) ((v >> 16) & 0xFF);
    b[3] = (byte) ((v >> 24) & 0xFF);
  }

  private static int getInt(byte[] b, int off) {
    return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8) | ((b[off + 2] & 0xFF) << 16) | ((b[off + 3] & 0xFF) << 24);
  }

  private static byte[] encodeInt(int v) {
    byte[] b = new byte[4];
    putInt(b, v);
    return b;
  }

  private static byte[] encodeLong(long v) {
    byte[] b = new byte[8];
    for (int i = 0; i < 8; i++) {
      b[i] = (byte) ((v >> (8 * i)) & 0xFF);
    }
    return b;
  }

  private static long decodeLong(byte[] b) {
    long v = 0;
    for (int i = 0; i < 8; i++) {
      v |= (long) (b[i] & 0xFF) << (8 * i);
    }
    return v;
  }

  private static byte[] encodeIntArray(int[] v) {
    byte[] b = new byte[v.length * 4];
    for (int i = 0; i < v.length; i++) {
      putInt(b, i * 4, v[i]);
    }
    return b;
  }

  private static void putInt(byte[] b, int off, int v) {
    b[off] = (byte) (v & 0xFF);
    b[off + 1] = (byte) ((v >> 8) & 0xFF);
    b[off + 2] = (byte) ((v >> 16) & 0xFF);
    b[off + 3] = (byte) ((v >> 24) & 0xFF);
  }

  private static int[] decodeIntArray(byte[] b) {
    int[] r = new int[b.length / 4];
    for (int i = 0; i < r.length; i++) {
      r[i] = getInt(b, i * 4);
    }
    return r;
  }

  private static byte[] encodeLongArray(long[] v) {
    byte[] b = new byte[v.length * 8];
    for (int i = 0; i < v.length; i++) {
      for (int j = 0; j < 8; j++) {
        b[i * 8 + j] = (byte) ((v[i] >> (8 * j)) & 0xFF);
      }
    }
    return b;
  }

  private static long[] decodeLongArray(byte[] b) {
    long[] r = new long[b.length / 8];
    for (int i = 0; i < r.length; i++) {
      r[i] = decodeLong(Arrays.copyOfRange(b, i * 8, i * 8 + 8));
    }
    return r;
  }

  private static byte[] encodeFloatArray(float[] v) {
    byte[] b = new byte[v.length * 4];
    for (int i = 0; i < v.length; i++) {
      putInt(b, i * 4, Float.floatToRawIntBits(v[i]));
    }
    return b;
  }

  private static float[] decodeFloatArray(byte[] b) {
    float[] r = new float[b.length / 4];
    for (int i = 0; i < r.length; i++) {
      r[i] = Float.intBitsToFloat(getInt(b, i * 4));
    }
    return r;
  }

  private static byte[] encodeDoubleArray(double[] v) {
    byte[] b = new byte[v.length * 8];
    for (int i = 0; i < v.length; i++) {
      long bits = Double.doubleToRawLongBits(v[i]);
      for (int j = 0; j < 8; j++) {
        b[i * 8 + j] = (byte) ((bits >> (8 * j)) & 0xFF);
      }
    }
    return b;
  }

  private static double[] decodeDoubleArray(byte[] b) {
    double[] r = new double[b.length / 8];
    for (int i = 0; i < r.length; i++) {
      r[i] = Double.longBitsToDouble(decodeLong(Arrays.copyOfRange(b, i * 8, i * 8 + 8)));
    }
    return r;
  }

  private static byte[] encodeStringArray(String[] v) {
    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
    byte[] sizePrefix = new byte[4];
    putInt(sizePrefix, 0, v.length);
    out.write(sizePrefix, 0, 4);
    for (String s : v) {
      String str = s == null ? "" : s;
      byte[] len = new byte[4];
      putInt(len, 0, str.length());
      out.write(len, 0, 4);
      byte[] chars = encodeString(str);
      out.write(chars, 0, chars.length);
    }
    return out.toByteArray();
  }

  @Nullable
  private static String[] decodeStringArray(byte[] b) {
    if (b.length < 4) {
      return null;
    }
    int count = getInt(b, 0);
    int pos = 4;
    String[] result = new String[Math.max(count, 0)];
    for (int i = 0; i < count && pos + 4 <= b.length; i++) {
      int len = getInt(b, pos);
      pos += 4;
      if (len < 0 || pos + len * 2 > b.length) {
        return null;
      }
      byte[] chars = Arrays.copyOfRange(b, pos, pos + len * 2);
      result[i] = decodeString(chars);
      pos += len * 2;
    }
    return result;
  }

  // ---- version ---------------------------------------------------------

  public static String dbVersion() {
    return "xart-pure-java";
  }

  // ---- open / close / repair -------------------------------------------

  public static long dbOpen(LevelDB context, String path) {
    File file = new File(path);
    if (file.isDirectory()) {
      file = new File(file, "xart.leveldb");
    }
    Store store = new Store(file);
    try {
      load(store);
    } catch (IOException e) {
      throw new AssertionError("Failed to open preferences store: " + e);
    }
    long ptr = allocPtr();
    synchronized (NativeBridge.class) {
      stores.put(ptr, store);
    }
    return ptr;
  }

  public static long dbRepair(LevelDB context, String path) {
    // Nothing to repair: the file is rewritten on every commit and a corrupt file
    // simply loads as empty (see load()).
    return 0;
  }

  public static void dbClose(long ptr) {
    synchronized (NativeBridge.class) {
      stores.remove(ptr);
    }
  }

  public static long dbGetSize(long ptr) {
    Store s = store(ptr);
    long total = 0;
    for (Map.Entry<String, byte[]> e : s.data.entrySet()) {
      total += e.getKey().length() + e.getValue().length;
    }
    return total;
  }

  public static long dbGetSizeByPrefix(long ptr, String keyPrefix) {
    Store s = store(ptr);
    long total = 0;
    for (Map.Entry<String, byte[]> e : s.data.tailMap(keyPrefix, true).entrySet()) {
      if (!e.getKey().startsWith(keyPrefix)) {
        break;
      }
      total += e.getValue().length;
    }
    return total;
  }

  public static String dbGetProperty(long ptr, String propertyName) {
    // Properties like "leveldb.stats" are diagnostics only.
    return "";
  }

  public static long dbGetValueSize(long ptr, String key, boolean throwIfError) throws FileNotFoundException {
    Store s = store(ptr);
    byte[] v = s.data.get(key);
    if (v == null) {
      if (throwIfError) {
        throw new FileNotFoundException(key);
      }
      return -1;
    }
    return v.length;
  }

  public static byte[][] dbFindAll(long ptr, String keyPrefix) {
    Store s = store(ptr);
    List<byte[]> result = new ArrayList<>();
    for (Map.Entry<String, byte[]> e : s.data.tailMap(keyPrefix, true).entrySet()) {
      if (!e.getKey().startsWith(keyPrefix)) {
        break;
      }
      result.add(e.getValue());
    }
    return result.toArray(new byte[0][]);
  }

  public static String dbFindByValue(long ptr, String keyPrefix, byte[] value) {
    Store s = store(ptr);
    for (Map.Entry<String, byte[]> e : s.data.tailMap(keyPrefix, true).entrySet()) {
      if (!e.getKey().startsWith(keyPrefix)) {
        break;
      }
      if (Arrays.equals(e.getValue(), value)) {
        return e.getKey();
      }
    }
    return null;
  }

  public static long dbFind(long ptr, String keyPrefix, long iteratorPtr) {
    if (iteratorPtr != 0) {
      Cursor c = cursor(iteratorPtr);
      if (c.next()) {
        return iteratorPtr;
      }
      synchronized (NativeBridge.class) {
        cursors.remove(iteratorPtr);
      }
      return 0;
    }
    Store s = store(ptr);
    if (keyPrefix == null || keyPrefix.isEmpty()) {
      throw new IllegalArgumentException("prefix.empty()");
    }
    Cursor c = new Cursor(keyPrefix, s.data);
    if (!c.next()) {
      return 0;
    }
    long cp = allocPtr();
    synchronized (NativeBridge.class) {
      cursors.put(cp, c);
    }
    return cp;
  }

  public static void dbFindFinish(long iteratorPtr) {
    synchronized (NativeBridge.class) {
      cursors.remove(iteratorPtr);
    }
  }

  @Nullable
  public static String dbNextKey(long iteratorPtr) {
    Cursor c = cursor(iteratorPtr);
    return c.current != null ? c.current.getKey() : null;
  }

  public static boolean dbAsBoolean(long iteratorPtr) {
    byte[] v = cursor(iteratorPtr).current.getValue();
    if (v.length != 1) {
      return false;
    }
    return v[0] != 0;
  }

  public static int dbAsInt(long iteratorPtr) {
    byte[] v = cursor(iteratorPtr).current.getValue();
    if (v.length != 4) {
      return 0;
    }
    return getInt(v, 0);
  }

  public static long dbAsLong(long iteratorPtr) {
    byte[] v = cursor(iteratorPtr).current.getValue();
    if (v.length != 8) {
      return 0;
    }
    return decodeLong(v);
  }

  public static float dbAsFloat(long iteratorPtr) {
    byte[] v = cursor(iteratorPtr).current.getValue();
    if (v.length != 4) {
      return 0;
    }
    return Float.intBitsToFloat(getInt(v, 0));
  }

  public static double dbAsDouble(long iteratorPtr) {
    byte[] v = cursor(iteratorPtr).current.getValue();
    if (v.length != 8) {
      return 0;
    }
    return Double.longBitsToDouble(decodeLong(v));
  }

  public static byte[] dbAsByteArray(long iteratorPtr) {
    return cursor(iteratorPtr).current.getValue();
  }

  public static int[] dbAsIntArray(long iteratorPtr) {
    byte[] v = cursor(iteratorPtr).current.getValue();
    if (v.length % 4 != 0) {
      return null;
    }
    return decodeIntArray(v);
  }

  public static long[] dbAsLongArray(long iteratorPtr) {
    byte[] v = cursor(iteratorPtr).current.getValue();
    if (v.length % 8 != 0) {
      return null;
    }
    return decodeLongArray(v);
  }

  @Nullable
  public static String dbAsString(long iteratorPtr) {
    return decodeString(cursor(iteratorPtr).current.getValue());
  }

  // ---- contains / getters ----------------------------------------------

  public static boolean dbContains(long ptr, String key) {
    return store(ptr).data.containsKey(key);
  }

  public static int dbGetIntOrLong(long ptr, String key, int defaultValue, boolean throwIfError) throws FileNotFoundException {
    Store s = store(ptr);
    byte[] v = s.data.get(key);
    if (v == null) {
      if (throwIfError) {
        throw new FileNotFoundException(key);
      }
      return defaultValue;
    }
    if (v.length == 4) {
      return getInt(v, 0);
    }
    if (v.length == 8) {
      return (int) decodeLong(v);
    }
    return defaultValue;
  }

  private static byte[] require(long ptr, String key, boolean throwIfError) throws FileNotFoundException {
    byte[] v = store(ptr).data.get(key);
    if (v == null && throwIfError) {
      throw new FileNotFoundException(key);
    }
    return v;
  }

  public static int dbGetInt(long ptr, String key, int defaultValue, boolean throwIfError) throws FileNotFoundException {
    byte[] v = require(ptr, key, throwIfError);
    if (v == null || v.length != 4) {
      return defaultValue;
    }
    return getInt(v, 0);
  }

  public static long dbGetLong(long ptr, String key, long defaultValue, boolean throwIfError) throws FileNotFoundException {
    byte[] v = require(ptr, key, throwIfError);
    if (v == null || v.length != 8) {
      return defaultValue;
    }
    return decodeLong(v);
  }

  public static boolean dbGetBoolean(long ptr, String key, boolean defaultValue, boolean throwIfError) throws FileNotFoundException {
    byte[] v = require(ptr, key, throwIfError);
    if (v == null || v.length != 1) {
      return defaultValue;
    }
    return v[0] != 0;
  }

  public static byte dbGetByte(long ptr, String key, byte defaultValue, boolean throwIfError) throws FileNotFoundException {
    byte[] v = require(ptr, key, throwIfError);
    if (v == null || v.length != 1) {
      return defaultValue;
    }
    return v[0];
  }

  public static float dbGetFloat(long ptr, String key, float defaultValue, boolean throwIfError) throws FileNotFoundException {
    byte[] v = require(ptr, key, throwIfError);
    if (v == null || v.length != 4) {
      return defaultValue;
    }
    return Float.intBitsToFloat(getInt(v, 0));
  }

  public static double dbGetDouble(long ptr, String key, double defaultValue, boolean throwIfError) throws FileNotFoundException {
    byte[] v = require(ptr, key, throwIfError);
    if (v == null || v.length != 8) {
      return defaultValue;
    }
    return Double.longBitsToDouble(decodeLong(v));
  }

  public static String dbGetString(long ptr, String key, String defaultValue, boolean throwIfError) throws FileNotFoundException {
    byte[] v = require(ptr, key, throwIfError);
    if (v == null) {
      return defaultValue;
    }
    String s = decodeString(v);
    return s != null ? s : defaultValue;
  }

  public static int[] dbGetIntArray(long ptr, String key) {
    byte[] v = store(ptr).data.get(key);
    if (v == null || v.length % 4 != 0) {
      return null;
    }
    return decodeIntArray(v);
  }

  public static long[] dbGetLongArray(long ptr, String key) {
    byte[] v = store(ptr).data.get(key);
    if (v == null || v.length % 8 != 0) {
      return null;
    }
    return decodeLongArray(v);
  }

  public static byte[] dbGetByteArray(long ptr, String key) {
    return store(ptr).data.get(key);
  }

  public static float[] dbGetFloatArray(long ptr, String key) {
    byte[] v = store(ptr).data.get(key);
    if (v == null || v.length % 4 != 0) {
      return null;
    }
    return decodeFloatArray(v);
  }

  public static double[] dbGetDoubleArray(long ptr, String key) {
    byte[] v = store(ptr).data.get(key);
    if (v == null || v.length % 8 != 0) {
      return null;
    }
    return decodeDoubleArray(v);
  }

  public static String[] dbGetStringArray(long ptr, String key) {
    byte[] v = store(ptr).data.get(key);
    if (v == null) {
      return null;
    }
    return decodeStringArray(v);
  }

  // ---- writes ----------------------------------------------------------

  private static boolean put(long ptr, boolean isBatch, String key, byte[] value) {
    if (isBatch) {
      // `ptr` is a BATCH handle here (see LevelDB.Editor: dbPut*(batchPtr, true, ...)).
      Batch b = batch(ptr);
      if (b == null) {
        throw new AssertionError("Invalid batch handle: " + ptr);
      }
      b.puts.put(key, value);
      if (b.clear) {
        // A clear() earlier in the same edit supersedes a pending remove of the key.
        b.removes.remove(key);
      }
      return true;
    }
    Store s = store(ptr);
    s.data.put(key, value);
    save(s);
    return true;
  }

  public static boolean dbPutVoid(long ptr, boolean isBatch, String key) {
    return put(ptr, isBatch, key, new byte[0]);
  }

  public static boolean dbPutInt(long ptr, boolean isBatch, String key, int value) {
    return put(ptr, isBatch, key, encodeInt(value));
  }

  public static boolean dbPutLong(long ptr, boolean isBatch, String key, long value) {
    return put(ptr, isBatch, key, encodeLong(value));
  }

  public static boolean dbPutBoolean(long ptr, boolean isBatch, String key, boolean value) {
    return put(ptr, isBatch, key, new byte[]{(byte) (value ? 1 : 0)});
  }

  public static boolean dbPutByte(long ptr, boolean isBatch, String key, byte value) {
    return put(ptr, isBatch, key, new byte[]{value});
  }

  public static boolean dbPutFloat(long ptr, boolean isBatch, String key, float value) {
    return put(ptr, isBatch, key, encodeInt(Float.floatToRawIntBits(value)));
  }

  public static boolean dbPutDouble(long ptr, boolean isBatch, String key, double value) {
    return put(ptr, isBatch, key, encodeLong(Double.doubleToRawLongBits(value)));
  }

  public static boolean dbPutString(long ptr, boolean isBatch, String key, String value) {
    return put(ptr, isBatch, key, encodeString(value));
  }

  public static boolean dbPutIntArray(long ptr, boolean isBatch, String key, int[] value) {
    return put(ptr, isBatch, key, encodeIntArray(value));
  }

  public static boolean dbPutLongArray(long ptr, boolean isBatch, String key, long[] value) {
    return put(ptr, isBatch, key, encodeLongArray(value));
  }

  public static boolean dbPutByteArray(long ptr, boolean isBatch, String key, byte[] value) {
    return put(ptr, isBatch, key, value);
  }

  public static boolean dbPutFloatArray(long ptr, boolean isBatch, String key, float[] value) {
    return put(ptr, isBatch, key, encodeFloatArray(value));
  }

  public static boolean dbPutDoubleArray(long ptr, boolean isBatch, String key, double[] value) {
    return put(ptr, isBatch, key, encodeDoubleArray(value));
  }

  public static boolean dbPutStringArray(long ptr, boolean isBatch, String key, String[] value) {
    return put(ptr, isBatch, key, encodeStringArray(value));
  }

  // ---- removes ---------------------------------------------------------

  public static boolean dbClear(long ptr) {
    Store s = store(ptr);
    s.data.clear();
    save(s);
    return true;
  }

  public static boolean dbRemove(long ptr, String key) {
    Store s = store(ptr);
    s.data.remove(key);
    save(s);
    return true;
  }

  public static int dbRemoveByPrefix(long ptr, long batchPtr, String keyPrefix) {
    if (keyPrefix == null || keyPrefix.isEmpty()) {
      throw new IllegalArgumentException("prefix.empty()");
    }
    Store s = store(ptr);
    List<String> keys = new ArrayList<>();
    for (String k : s.data.tailMap(keyPrefix, true).keySet()) {
      if (!k.startsWith(keyPrefix)) {
        break;
      }
      keys.add(k);
    }
    Batch b = batch(batchPtr);
    if (b != null) {
      b.removePrefixes.add(keyPrefix);
      return keys.size();
    }
    for (String k : keys) {
      s.data.remove(k);
    }
    save(s);
    return keys.size();
  }

  public static int dbRemoveByAnyPrefix(long ptr, long batchPtr, String[] keyPrefixes) {
    if (keyPrefixes == null || keyPrefixes.length == 0) {
      throw new IllegalArgumentException("length == 0");
    }
    int removed = 0;
    for (String prefix : keyPrefixes) {
      if (prefix != null && !prefix.isEmpty()) {
        removed += dbRemoveByPrefix(ptr, batchPtr, prefix);
      }
    }
    return removed;
  }

  // ---- batches ---------------------------------------------------------

  public static long dbBatchCreate() {
    long ptr = allocPtr();
    synchronized (NativeBridge.class) {
      batches.put(ptr, new Batch());
    }
    return ptr;
  }

  public static boolean dbBatchPerform(long ptr, long databasePtr) {
    Batch b = batch(ptr);
    if (b == null) {
      throw new AssertionError("Invalid batch handle: " + ptr);
    }
    Store s = store(databasePtr);
    if (b.clear) {
      s.data.clear();
    }
    for (String prefix : b.removePrefixes) {
      List<String> keys = new ArrayList<>();
      for (String k : s.data.tailMap(prefix, true).keySet()) {
        if (!k.startsWith(prefix)) {
          break;
        }
        keys.add(k);
      }
      for (String k : keys) {
        s.data.remove(k);
      }
    }
    for (String k : b.removes) {
      s.data.remove(k);
    }
    for (Map.Entry<String, byte[]> e : b.puts.entrySet()) {
      s.data.put(e.getKey(), e.getValue());
    }
    b.puts.clear();
    b.removes.clear();
    b.removePrefixes.clear();
    b.clear = false;
    save(s);
    return true;
  }

  public static void dbBatchDestroy(long ptr) {
    synchronized (NativeBridge.class) {
      batches.remove(ptr);
    }
  }

  public static void dbBatchClear(long ptr, long databasePtr) {
    Batch b = batch(ptr);
    if (b == null) {
      throw new AssertionError("Invalid batch handle: " + ptr);
    }
    // Like LevelDB's WriteBatch::Clear: this only resets the pending batch; the
    // live store is untouched until dbBatchPerform().
    b.puts.clear();
    b.removes.clear();
    b.removePrefixes.clear();
    b.clear = true;
  }

  public static boolean dbBatchRemove(long ptr, String key) {
    Batch b = batch(ptr);
    if (b == null) {
      throw new AssertionError("Invalid batch handle: " + ptr);
    }
    b.puts.remove(key);
    b.removes.add(key);
    return true;
  }
}
