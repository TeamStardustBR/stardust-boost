package br.com.teamstardust.boost;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.Test;

class OcclusionTest {
	private static final AABB COW = new AABB(9.5, 0, -0.5, 10.5, 1.5, 0.5);

	private static boolean hidden(AABB box, Occlusion.Opaque world) {
		return Occlusion.hidden(0.5, 1.6, 0.3, box, world);
	}

	@Test
	void paredeInteiraEsconde() {
		assertTrue(hidden(COW, (x, y, z) -> x == 5));
		assertFalse(hidden(COW, (x, y, z) -> false));
		assertFalse(hidden(COW, (x, y, z) -> x == 12)); // atrás da entidade
	}

	@Test
	void frestaDeUmBlocoRevela() {
		for (int wall = 1; wall <= 8; wall++) { // abertura na linha até o meio da vaca
			int w = wall;
			int holeY = (int) Math.floor(1.6 + (0.75 - 1.6) * (w + 0.5 - 0.5) / 9.5);
			int holeZ = (int) Math.floor(0.3 - 0.3 * w / 9.5);
			assertFalse(hidden(COW, (x, y, z) -> x == w && !(y == holeY && z == holeZ)), "parede em " + w);
		}
	}

	@Test
	void muroBaixoSoEscondeOQueCobre() {
		assertTrue(hidden(COW, (x, y, z) -> x == 8 && y <= 1));
		assertFalse(hidden(COW, (x, y, z) -> x == 8 && y <= 0));
	}

	@Test
	void naDuvidaDesenha() {
		assertFalse(hidden(new AABB(0, 0, 0, 2, 2, 2), (x, y, z) -> true)); // câmera dentro da caixa
		assertFalse(hidden(COW, (x, y, z) -> true)); // câmera dentro de um bloco
		assertFalse(hidden(new AABB(9, 0, -20, 10, 2, 20), (x, y, z) -> x == 5)); // grande demais
		assertFalse(hidden(new AABB(Double.NaN, 0, 0, 1, 1, 1), (x, y, z) -> x == 5));
	}

	@Test
	void direcoesNegativasEDiagonais() {
		AABB box = new AABB(-11, -9, -11, -10, -8, -10);
		assertTrue(hidden(box, (x, y, z) -> x == -4 || z == -4 || y == -4));
		assertFalse(hidden(box, (x, y, z) -> x == -4 && z > -3));
	}

	@Test
	void cameraNaBordaDaCaixaNaoEsconde() {
		assertFalse(Occlusion.hidden(8.5, 2, 8.5, new AABB(4.5, 0, 8.5, 8.5, 4, 12.5), (x, y, z) -> false));
	}
}
