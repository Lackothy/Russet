package mcopt.metal.lod;

import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.Arrays;

import static java.lang.foreign.ValueLayout.JAVA_INT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LodMeshFloatingTest {

    private static final int LOG_N = 8;
    private static final int N = 1 << LOG_N;
    private static final int CAP = 200_000;
    private static final int HEADER = 64 * 32;
    private static final int FACE_TOP = 0;
    private static final int FACE_BOTTOM = 5;

    private record Mesh(int[] face, int[] kind, int[] low, int[] high, boolean[] skirt, boolean occluders) {
        int count() {
            return this.face.length;
        }
    }

    private static int[] island(boolean any) {
        int[] geom = new int[N * N];
        Arrays.fill(geom, LodClip.EMPTY_WORD);
        if (any) {
            for (int z = 20; z < 30; z++) {
                for (int x = 20; x < 30; x++) geom[z * N + x] = LodClip.geomWord(60, false) | LodClip.depthBits(20);
            }
        }
        return geom;
    }

    private static Mesh mesh(int[] geom, boolean floating) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment g = arena.allocate(JAVA_INT, geom.length);
            MemorySegment.copy(geom, 0, g, JAVA_INT, 0, geom.length);
            MemorySegment header = arena.allocate(JAVA_INT, HEADER);
            MemorySegment quads = arena.allocate(JAVA_INT, 2L * CAP);
            int n = LodNative.meshTile(g.address(), 0, 0, 0, 0, LOG_N, 3, 0, 0, 15, 8, header.address(), quads.address(), CAP, floating);
            assertTrue(n >= 0, "the quads didn't fit");
            int[] face = new int[n], kind = new int[n], low = new int[n], high = new int[n];
            boolean[] skirt = new boolean[n];
            for (int k = 0; k < n; k++) {
                int w0 = quads.getAtIndex(JAVA_INT, 2L * k), w1 = quads.getAtIndex(JAVA_INT, 2L * k + 1);
                face[k] = w0 >>> 26 & 7;
                kind[k] = w0 >>> 29 & 3;
                skirt[k] = w0 < 0;
                int y0 = (w1 & 0xFFF) - 512, y1 = (w1 >>> 12 & 0xFFF) - 512;
                low[k] = Math.min(y0, y1);
                high[k] = Math.max(y0, y1);
            }
            boolean occluders = false;
            for (int b = 0; b < HEADER / 32; b++) {
                for (int k = 16; k < 24; k++) occluders |= (header.getAtIndex(JAVA_INT, b * 32L + k) & 0xFFFFFF) != 0;
            }
            return new Mesh(face, kind, low, high, skirt, occluders);
        }
    }

    @Test
    void anIslandFloatsWithAnUnderside() {
        Mesh m = mesh(island(true), true);
        assertTrue(m.count() > 0);
        for (int k = 0; k < m.count(); k++) {
            assertTrue(m.low()[k] >= 40 && m.high()[k] <= 60, "a quad from y " + m.low()[k] + " to " + m.high()[k]);
        }
        assertTrue(Arrays.stream(m.face()).anyMatch(f -> f == FACE_TOP), "no top");
        assertTrue(Arrays.stream(m.face()).anyMatch(f -> f == FACE_BOTTOM), "no underside");
        assertTrue(!m.occluders(), "a floating tile hides nothing behind it for sure");
    }

    @Test
    void theVoidIsEmpty() {
        assertEquals(0, mesh(island(false), true).count());
    }

    @Test
    void wetSkirtsAreTheWatersBody() {
        int[] geom = new int[N * N];
        for (int z = 0; z < N; z++) {
            for (int x = 0; x < N; x++) geom[z * N + x] = x < 32 ? LodClip.geomWord(62, true) | LodClip.waterDepthBits(20) : LodClip.geomWord(70, false);
        }
        Mesh m = mesh(geom, false);
        int wet = 0, dry = 0;
        for (int k = 0; k < m.count(); k++) {
            if (!m.skirt()[k]) {
                assertTrue(m.kind()[k] != 3, "only skirts are the water's body");
                continue;
            }
            if (m.high()[k] == 62) {
                assertEquals(3, m.kind()[k], "a wet cell's skirt");
                wet++;
            } else {
                assertEquals(70, m.high()[k]);
                assertEquals(0, m.kind()[k], "a dry cell's skirt");
                dry++;
            }
        }
        assertTrue(wet > 0 && dry > 0, wet + " wet and " + dry + " dry skirts");
    }

    @Test
    void solidColumnsReachTheBottomOfTheWorld() {
        Mesh m = mesh(island(true), false);
        assertTrue(Arrays.stream(m.low()).anyMatch(y -> y <= -512));
    }
}
