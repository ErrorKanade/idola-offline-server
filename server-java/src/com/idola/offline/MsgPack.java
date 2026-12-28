package com.idola.offline;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;

/**
 * Pure-Java zero-dependency MessagePack v5 encoder/decoder bridging org.json types.
 * Compatible with Android API 19+ built-in org.json and desktop org.json.
 */
public final class MsgPack {

    private MsgPack() {}

    public static byte[] pack(Object obj) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(2048);
        writeValue(out, obj);
        return out.toByteArray();
    }

    private static void writeValue(ByteArrayOutputStream out, Object val) throws IOException {
        if (val == null || val == JSONObject.NULL) {
            out.write(0xC0);
        } else if (val instanceof Boolean) {
            out.write(((Boolean) val).booleanValue() ? 0xC3 : 0xC2);
        } else if (val instanceof Byte || val instanceof Short || val instanceof Integer || val instanceof Long) {
            writeLong(out, ((Number) val).longValue());
        } else if (val instanceof Float) {
            out.write(0xCA);
            int bits = Float.floatToIntBits(((Float) val).floatValue());
            writeIntBE(out, bits);
        } else if (val instanceof Double) {
            double d = ((Double) val).doubleValue();
            // Match Python int/float expectations when JSON parses whole numbers cleanly
            out.write(0xCB);
            long bits = Double.doubleToLongBits(d);
            writeLongBE(out, bits);
        } else if (val instanceof Number) {
            double d = ((Number) val).doubleValue();
            if (d == Math.floor(d) && !Double.isInfinite(d) && d >= Long.MIN_VALUE && d <= Long.MAX_VALUE) {
                writeLong(out, (long) d);
            } else {
                out.write(0xCB);
                writeLongBE(out, Double.doubleToLongBits(d));
            }
        } else if (val instanceof String) {
            writeString(out, (String) val);
        } else if (val instanceof byte[]) {
            byte[] b = (byte[]) val;
            int len = b.length;
            if (len <= 0xFF) {
                out.write(0xC4);
                out.write(len);
            } else if (len <= 0xFFFF) {
                out.write(0xC5);
                writeShortBE(out, len);
            } else {
                out.write(0xC6);
                writeIntBE(out, len);
            }
            out.write(b);
        } else if (val instanceof JSONArray) {
            JSONArray arr = (JSONArray) val;
            int len = arr.length();
            if (len <= 15) {
                out.write(0x90 | len);
            } else if (len <= 0xFFFF) {
                out.write(0xDC);
                writeShortBE(out, len);
            } else {
                out.write(0xDD);
                writeIntBE(out, len);
            }
            for (int i = 0; i < len; i++) {
                writeValue(out, arr.opt(i));
            }
        } else if (val instanceof JSONObject) {
            JSONObject map = (JSONObject) val;
            int len = map.length();
            if (len <= 15) {
                out.write(0x80 | len);
            } else if (len <= 0xFFFF) {
                out.write(0xDE);
                writeShortBE(out, len);
            } else {
                out.write(0xDF);
                writeIntBE(out, len);
            }
            Iterator<String> it = map.keys();
            while (it.hasNext()) {
                String k = it.next();
                writeString(out, k);
                writeValue(out, map.opt(k));
            }
        } else {
            writeString(out, String.valueOf(val));
        }
    }

    private static void writeLong(ByteArrayOutputStream out, long v) {
        if (v >= 0) {
            if (v <= 0x7FL) {
                out.write((int) v);
            } else if (v <= 0xFFL) {
                out.write(0xCC);
                out.write((int) v);
            } else if (v <= 0xFFFFL) {
                out.write(0xCD);
                writeShortBE(out, (int) v);
            } else if (v <= 0xFFFFFFFFL) {
                out.write(0xCE);
                writeIntBE(out, (int) v);
            } else {
                out.write(0xCF);
                writeLongBE(out, v);
            }
        } else {
            if (v >= -32L) {
                out.write((int) (v & 0xFF));
            } else if (v >= Byte.MIN_VALUE) {
                out.write(0xD0);
                out.write((int) (v & 0xFF));
            } else if (v >= Short.MIN_VALUE) {
                out.write(0xD1);
                writeShortBE(out, (int) v);
            } else if (v >= Integer.MIN_VALUE) {
                out.write(0xD2);
                writeIntBE(out, (int) v);
            } else {
                out.write(0xD3);
                writeLongBE(out, v);
            }
        }
    }

    private static void writeString(ByteArrayOutputStream out, String s) throws IOException {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        int len = b.length;
        if (len <= 31) {
            out.write(0xA0 | len);
        } else if (len <= 0xFF) {
            out.write(0xD9);
            out.write(len);
        } else if (len <= 0xFFFF) {
            out.write(0xDA);
            writeShortBE(out, len);
        } else {
            out.write(0xDB);
            writeIntBE(out, len);
        }
        out.write(b);
    }

    private static void writeShortBE(ByteArrayOutputStream out, int v) {
        out.write((v >>> 8) & 0xFF);
        out.write(v & 0xFF);
    }

    private static void writeIntBE(ByteArrayOutputStream out, int v) {
        out.write((v >>> 24) & 0xFF);
        out.write((v >>> 16) & 0xFF);
        out.write((v >>> 8) & 0xFF);
        out.write(v & 0xFF);
    }

    private static void writeLongBE(ByteArrayOutputStream out, long v) {
        out.write((int) ((v >>> 56) & 0xFF));
        out.write((int) ((v >>> 48) & 0xFF));
        out.write((int) ((v >>> 40) & 0xFF));
        out.write((int) ((v >>> 32) & 0xFF));
        out.write((int) ((v >>> 24) & 0xFF));
        out.write((int) ((v >>> 16) & 0xFF));
        out.write((int) ((v >>> 8) & 0xFF));
        out.write((int) (v & 0xFF));
    }

    // ---- Decoder ----

    public static Object unpack(byte[] data) throws IOException, JSONException {
        Reader r = new Reader(data);
        return r.readValue();
    }

    private static final class Reader {
        private final byte[] buf;
        private int pos;

        Reader(byte[] buf) {
            this.buf = buf;
            this.pos = 0;
        }

        private int u8() throws IOException {
            if (pos >= buf.length) throw new IOException("Unexpected EOF in MsgPack");
            return buf[pos++] & 0xFF;
        }

        private int u16() throws IOException {
            return (u8() << 8) | u8();
        }

        private long u32() throws IOException {
            return ((long) u8() << 24) | ((long) u8() << 16) | ((long) u8() << 8) | (long) u8();
        }

        private long s64() throws IOException {
            long hi = u32();
            long lo = u32();
            return (hi << 32) | (lo & 0xFFFFFFFFL);
        }

        private byte[] bytes(int n) throws IOException {
            if (n < 0 || pos + n > buf.length) throw new IOException("Truncated MsgPack bytes: " + n);
            byte[] out = new byte[n];
            System.arraycopy(buf, pos, out, 0, n);
            pos += n;
            return out;
        }

        Object readValue() throws IOException, JSONException {
            int b = u8();
            if ((b & 0x80) == 0) {
                return Integer.valueOf(b); // positive fixint
            }
            if ((b & 0xE0) == 0xE0) {
                return Integer.valueOf((byte) b); // negative fixint
            }
            if ((b & 0xE0) == 0xA0) {
                return new String(bytes(b & 0x1F), StandardCharsets.UTF_8); // fixstr
            }
            if ((b & 0xF0) == 0x90) {
                return readArray(b & 0x0F);
            }
            if ((b & 0xF0) == 0x80) {
                return readMap(b & 0x0F);
            }
            switch (b) {
                case 0xC0: return JSONObject.NULL;
                case 0xC2: return Boolean.FALSE;
                case 0xC3: return Boolean.TRUE;
                case 0xC4: return new String(bytes(u8()), StandardCharsets.UTF_8);
                case 0xC5: return new String(bytes(u16()), StandardCharsets.UTF_8);
                case 0xC6: return new String(bytes((int) u32()), StandardCharsets.UTF_8);
                case 0xC7: { int n = u8(); u8(); bytes(n); return JSONObject.NULL; }
                case 0xC8: { int n = u16(); u8(); bytes(n); return JSONObject.NULL; }
                case 0xC9: { int n = (int) u32(); u8(); bytes(n); return JSONObject.NULL; }
                case 0xCA: return Double.valueOf(Float.intBitsToFloat((int) u32()));
                case 0xCB: return Double.valueOf(Double.longBitsToDouble(s64()));
                case 0xCC: return Integer.valueOf(u8());
                case 0xCD: return Integer.valueOf(u16());
                case 0xCE: {
                    long v = u32();
                    return v <= Integer.MAX_VALUE ? (Number) Integer.valueOf((int) v) : Long.valueOf(v);
                }
                case 0xCF: return Long.valueOf(s64());
                case 0xD0: return Integer.valueOf((byte) u8());
                case 0xD1: return Integer.valueOf((short) u16());
                case 0xD2: return Integer.valueOf((int) u32());
                case 0xD3: return Long.valueOf(s64());
                case 0xD4: u8(); bytes(1); return JSONObject.NULL;
                case 0xD5: u8(); bytes(2); return JSONObject.NULL;
                case 0xD6: u8(); bytes(4); return JSONObject.NULL;
                case 0xD7: u8(); bytes(8); return JSONObject.NULL;
                case 0xD8: u8(); bytes(16); return JSONObject.NULL;
                case 0xD9: return new String(bytes(u8()), StandardCharsets.UTF_8);
                case 0xDA: return new String(bytes(u16()), StandardCharsets.UTF_8);
                case 0xDB: return new String(bytes((int) u32()), StandardCharsets.UTF_8);
                case 0xDC: return readArray(u16());
                case 0xDD: return readArray((int) u32());
                case 0xDE: return readMap(u16());
                case 0xDF: return readMap((int) u32());
                default:
                    throw new IOException("Unknown MsgPack tag: 0x" + Integer.toHexString(b));
            }
        }

        private JSONArray readArray(int len) throws IOException, JSONException {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < len; i++) {
                arr.put(readValue());
            }
            return arr;
        }

        private JSONObject readMap(int len) throws IOException, JSONException {
            JSONObject obj = new JSONObject();
            for (int i = 0; i < len; i++) {
                Object k = readValue();
                Object v = readValue();
                obj.put(String.valueOf(k), v == null ? JSONObject.NULL : v);
            }
            return obj;
        }
    }
}
