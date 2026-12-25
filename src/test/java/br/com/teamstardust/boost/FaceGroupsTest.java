package br.com.teamstardust.boost;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Test;

class FaceGroupsTest {
	private static final int VERTEX = 16; // posição + um marcador

	private static void quad(ByteBuffer b, int id, float... p) {
		for (int i = 0; i < 12; i += 3) b.putFloat(p[i]).putFloat(p[i + 1]).putFloat(p[i + 2]).putInt(id);
	}

	/** Face para cima (anti-horária vista de cima) na altura y. */
	private static void up(ByteBuffer b, int id, float y) {
		quad(b, id, 0, y, 0, 0, y, 1, 1, y, 1, 1, y, 0);
	}

	@Test
	void agrupaSemTrocarAOrdemEDetectaDirecao() {
		ByteBuffer b = ByteBuffer.allocateDirect(VERTEX * 4 * 5).order(ByteOrder.nativeOrder());
		quad(b, 1, 0, 3, 0, 1, 3, 0, 1, 3, 1, 0, 3, 1); // para baixo
		up(b, 2, 9);
		quad(b, 3, 0, 0, 0, 1, 0, 1, 1, 1, 1, 0, 1, 0); // diagonal, como flores
		up(b, 4, 5);
		quad(b, 5, 7, 0, 0, 7, 1, 0, 7, 1, 1, 7, 0, 1); // para +x
		FaceGroups f = FaceGroups.sort(b.flip(), VERTEX, 5);

		int[] ids = new int[5];
		for (int q = 0; q < 5; q++) ids[q] = b.getInt(q * VERTEX * 4 + 12);
		assertArrayEquals(new int[] {2, 4, 3, 5, 1}, ids);
		assertArrayEquals(new int[] {0, 0, 0, 2, 3, 4, 4, 5}, f.start());

		int none = 1 << FaceGroups.NONE, py = 1 << FaceGroups.PY, ny = 1 << FaceGroups.NY, px = 1 << FaceGroups.PX;
		assertEquals(none | py, f.visible(0, 20, 0)); // acima: só topo; grupos vazios nunca aparecem
		assertEquals(none | ny, f.visible(0, -20, 0));
		assertEquals(none | ny | px, f.visible(8, 3.5f, 0)); // a face mais baixa de cima está em 5
		assertEquals(none | py | px, f.visible(6.5f, 4.5f, 0)); // margem de 1 bloco
	}
}
