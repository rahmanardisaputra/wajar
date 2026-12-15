import java.util.Random;

public final class CryptoUtil {
    private static final int[] SHA256_K = new int[] {
        0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
        0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
        0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
        0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2
    };

    private static final Random rng = new Random(System.currentTimeMillis());
    private static int nonceCounter = 1;

    private CryptoUtil() {}

    public static byte[] sha256(byte[] data) {
        int len = data.length;
        int totalBlocks = ((len + 9 + 63) / 64);
        byte[] padded = new byte[totalBlocks * 64];
        System.arraycopy(data, 0, padded, 0, len);
        padded[len] = (byte) 0x80;

        long bitLen = ((long) len) * 8L;
        int pLen = padded.length;
        for (int i = 0; i < 8; i++) {
            padded[pLen - 1 - i] = (byte) ((bitLen >>> (i * 8)) & 0xFF);
        }

        int h0 = 0x6a09e667;
        int h1 = 0xbb67ae85;
        int h2 = 0x3c6ef372;
        int h3 = 0xa54ff53a;
        int h4 = 0x510e527f;
        int h5 = 0x9b05688c;
        int h6 = 0x1f83d9ab;
        int h7 = 0x5be0cd19;

        int[] w = new int[64];
        for (int off = 0; off < pLen; off += 64) {
            for (int i = 0; i < 16; i++) {
                int j = off + (i * 4);
                w[i] = ((padded[j] & 0xFF) << 24)
                     | ((padded[j + 1] & 0xFF) << 16)
                     | ((padded[j + 2] & 0xFF) << 8)
                     | (padded[j + 3] & 0xFF);
            }
            for (int i = 16; i < 64; i++) {
                int s0 = rotr(w[i - 15], 7) ^ rotr(w[i - 15], 18) ^ (w[i - 15] >>> 3);
                int s1 = rotr(w[i - 2], 17) ^ rotr(w[i - 2], 19) ^ (w[i - 2] >>> 10);
                w[i] = w[i - 16] + s0 + w[i - 7] + s1;
            }

            int a = h0, b = h1, c = h2, d = h3;
            int e = h4, f = h5, g = h6, h = h7;

            for (int i = 0; i < 64; i++) {
                int s1 = rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25);
                int ch = (e & f) ^ ((~e) & g);
                int t1 = h + s1 + ch + SHA256_K[i] + w[i];
                int s0 = rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22);
                int maj = (a & b) ^ (a & c) ^ (b & c);
                int t2 = s0 + maj;

                h = g; g = f; f = e; e = d + t1;
                d = c; c = b; b = a; a = t1 + t2;
            }

            h0 += a; h1 += b; h2 += c; h3 += d;
            h4 += e; h5 += f; h6 += g; h7 += h;
        }

        byte[] out = new byte[32];
        writeBE32(out, 0, h0);
        writeBE32(out, 4, h1);
        writeBE32(out, 8, h2);
        writeBE32(out, 12, h3);
        writeBE32(out, 16, h4);
        writeBE32(out, 20, h5);
        writeBE32(out, 24, h6);
        writeBE32(out, 28, h7);
        return out;
    }

    public static byte[] hmacSha256(byte[] key, byte[] data) {
        byte[] k = key.length > 64 ? sha256(key) : key;
        byte[] ipad = new byte[64 + data.length];
        byte[] opad = new byte[64 + 32];
        for (int i = 0; i < 64; i++) {
            byte kb = i < k.length ? k[i] : 0;
            ipad[i] = (byte) (kb ^ 0x36);
            opad[i] = (byte) (kb ^ 0x5c);
        }
        System.arraycopy(data, 0, ipad, 64, data.length);
        byte[] inner = sha256(ipad);
        System.arraycopy(inner, 0, opad, 64, 32);
        return sha256(opad);
    }

    private static int rotr(int v, int c) {
        return (v >>> c) | (v << (32 - c));
    }

    private static int rotl(int v, int c) {
        return (v << c) | (v >>> (32 - c));
    }

    private static void writeBE32(byte[] b, int off, int v) {
        b[off] = (byte) ((v >>> 24) & 0xFF);
        b[off + 1] = (byte) ((v >>> 16) & 0xFF);
        b[off + 2] = (byte) ((v >>> 8) & 0xFF);
        b[off + 3] = (byte) (v & 0xFF);
    }

    private static int readLE32(byte[] b, int off) {
        return (b[off] & 0xFF)
             | ((b[off + 1] & 0xFF) << 8)
             | ((b[off + 2] & 0xFF) << 16)
             | ((b[off + 3] & 0xFF) << 24);
    }

    private static void writeLE32(byte[] b, int off, int v) {
        b[off] = (byte) (v & 0xFF);
        b[off + 1] = (byte) ((v >>> 8) & 0xFF);
        b[off + 2] = (byte) ((v >>> 16) & 0xFF);
        b[off + 3] = (byte) ((v >>> 24) & 0xFF);
    }

    private static void quarterRound(int[] s, int a, int b, int c, int d) {
        s[a] += s[b]; s[d] = rotl(s[d] ^ s[a], 16);
        s[c] += s[d]; s[b] = rotl(s[b] ^ s[c], 12);
        s[a] += s[b]; s[d] = rotl(s[d] ^ s[a], 8);
        s[c] += s[d]; s[b] = rotl(s[b] ^ s[c], 7);
    }

    private static byte[] chacha20Block(byte[] key32, int counter, byte[] nonce12) {
        int[] state = new int[16];
        state[0] = 0x61707865;
        state[1] = 0x3320646e;
        state[2] = 0x79622d32;
        state[3] = 0x6b206574;
        for (int i = 0; i < 8; i++) {
            state[4 + i] = readLE32(key32, i * 4);
        }
        state[12] = counter;
        state[13] = readLE32(nonce12, 0);
        state[14] = readLE32(nonce12, 4);
        state[15] = readLE32(nonce12, 8);

        int[] w = new int[16];
        System.arraycopy(state, 0, w, 0, 16);

        for (int i = 0; i < 10; i++) {
            quarterRound(w, 0, 4, 8, 12);
            quarterRound(w, 1, 5, 9, 13);
            quarterRound(w, 2, 6, 10, 14);
            quarterRound(w, 3, 7, 11, 15);
            quarterRound(w, 0, 5, 10, 15);
            quarterRound(w, 1, 6, 11, 12);
            quarterRound(w, 2, 7, 8, 13);
            quarterRound(w, 3, 4, 9, 14);
        }

        byte[] out = new byte[64];
        for (int i = 0; i < 16; i++) {
            writeLE32(out, i * 4, w[i] + state[i]);
        }
        return out;
    }

    public static byte[] chacha20Xor(byte[] key32, byte[] nonce12, int counterStart, byte[] input, int inOff, int inLen) {
        byte[] out = new byte[inLen];
        int counter = counterStart;
        for (int offset = 0; offset < inLen; offset += 64) {
            byte[] block = chacha20Block(key32, counter, nonce12);
            counter++;
            int n = inLen - offset;
            if (n > 64) n = 64;
            for (int i = 0; i < n; i++) {
                out[offset + i] = (byte) (input[inOff + offset + i] ^ block[i]);
            }
        }
        return out;
    }

    private static synchronized byte[] generateNonce12() {
        byte[] seed = new byte[24];
        long t = System.currentTimeMillis();
        long m = Runtime.getRuntime().freeMemory();
        int c = nonceCounter++;
        int r = rng.nextInt();
        for (int i = 0; i < 8; i++) seed[i] = (byte) ((t >>> (i * 8)) & 0xFF);
        for (int i = 0; i < 8; i++) seed[8 + i] = (byte) ((m >>> (i * 8)) & 0xFF);
        writeBE32(seed, 16, c);
        writeBE32(seed, 20, r);
        byte[] h = sha256(seed);
        byte[] n = new byte[12];
        System.arraycopy(h, 0, n, 0, 12);
        return n;
    }

    public static byte[] deriveKey(String prefix, String pin) {
        try {
            String s = new StringBuffer(prefix).append(pin == null ? "" : pin).toString();
            return sha256(s.getBytes("UTF-8"));
        } catch (Exception e) {
            return new byte[32];
        }
    }

    public static byte[] encryptPacket(String pin, byte[] plain) {
        byte[] encKey = deriveKey("NOKIAWA-ENC-V1:", pin);
        byte[] macKey = deriveKey("NOKIAWA-MAC-V1:", pin);
        byte[] nonce = generateNonce12();
        byte[] cipher = chacha20Xor(encKey, nonce, 1, plain, 0, plain.length);
        byte[] macInput = new byte[12 + cipher.length];
        System.arraycopy(nonce, 0, macInput, 0, 12);
        System.arraycopy(cipher, 0, macInput, 12, cipher.length);
        byte[] fullMac = hmacSha256(macKey, macInput);

        byte[] pkt = new byte[12 + cipher.length + 16];
        System.arraycopy(macInput, 0, pkt, 0, macInput.length);
        System.arraycopy(fullMac, 0, pkt, macInput.length, 16);
        return pkt;
    }

    public static byte[] decryptPacket(String pin, byte[] pkt) {
        if (pkt == null || pkt.length < 28) return null;
        byte[] encKey = deriveKey("NOKIAWA-ENC-V1:", pin);
        byte[] macKey = deriveKey("NOKIAWA-MAC-V1:", pin);

        int macInputLen = pkt.length - 16;
        byte[] macInput = new byte[macInputLen];
        System.arraycopy(pkt, 0, macInput, 0, macInputLen);
        byte[] expectedMac = hmacSha256(macKey, macInput);

        int diff = 0;
        for (int i = 0; i < 16; i++) {
            diff |= (pkt[macInputLen + i] ^ expectedMac[i]);
        }
        if (diff != 0) return null;

        byte[] nonce = new byte[12];
        System.arraycopy(pkt, 0, nonce, 0, 12);
        return chacha20Xor(encKey, nonce, 1, pkt, 12, macInputLen - 12);
    }
}
