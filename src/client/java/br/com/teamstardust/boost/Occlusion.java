package br.com.teamstardust.boost;

import net.minecraft.world.phys.AABB;

/** Diz se uma caixa está toda escondida atrás de blocos opacos, traçando linhas da câmera até a superfície dela. */
final class Occlusion {
	interface Opaque {
		boolean at(int x, int y, int z);
	}

	/** Uma fresta é maior que isso na superfície da caixa, exceto as vistas quase de lado. */
	private static final double SPACING = 0.5;
	private static final double MAX_SIZE = 8;

	private Occlusion() {}

	static boolean hidden(double cx, double cy, double cz, AABB box, Opaque opaque) {
		// com as bordas: em cima de uma delas nenhuma face seria testada
		boolean inside = cx >= box.minX && cx <= box.maxX && cy >= box.minY && cy <= box.maxY && cz >= box.minZ && cz <= box.maxZ;
		if (inside || !(Math.max(box.getXsize(), Math.max(box.getYsize(), box.getZsize())) <= MAX_SIZE)) return false;
		if (opaque.at(floor(cx), floor(cy), floor(cz))) return false; // câmera dentro de um bloco
		int nx = steps(box.getXsize()), ny = steps(box.getYsize()), nz = steps(box.getZsize());
		// todo ponto visível da entidade é visto através de uma face da caixa voltada para a câmera
		if (cx < box.minX || cx > box.maxX) {
			double x = cx < box.minX ? box.minX : box.maxX;
			for (int i = 0; i <= ny; i++) for (int j = 0; j <= nz; j++) {
				if (clear(cx, cy, cz, x, lerp(box.minY, box.maxY, i, ny), lerp(box.minZ, box.maxZ, j, nz), opaque)) return false;
			}
		}
		if (cy < box.minY || cy > box.maxY) {
			double y = cy < box.minY ? box.minY : box.maxY;
			for (int i = 0; i <= nx; i++) for (int j = 0; j <= nz; j++) {
				if (clear(cx, cy, cz, lerp(box.minX, box.maxX, i, nx), y, lerp(box.minZ, box.maxZ, j, nz), opaque)) return false;
			}
		}
		if (cz < box.minZ || cz > box.maxZ) {
			double z = cz < box.minZ ? box.minZ : box.maxZ;
			for (int i = 0; i <= nx; i++) for (int j = 0; j <= ny; j++) {
				if (clear(cx, cy, cz, lerp(box.minX, box.maxX, i, nx), lerp(box.minY, box.maxY, j, ny), z, opaque)) return false;
			}
		}
		return true;
	}

	/** Percorre bloco a bloco o segmento entre os dois pontos. */
	private static boolean clear(double x0, double y0, double z0, double x1, double y1, double z1, Opaque opaque) {
		double dx = x1 - x0, dy = y1 - y0, dz = z1 - z0;
		int x = floor(x0), y = floor(y0), z = floor(z0);
		int left = Math.abs(floor(x1) - x) + Math.abs(floor(y1) - y) + Math.abs(floor(z1) - z);
		int sx = dx > 0 ? 1 : -1, sy = dy > 0 ? 1 : -1, sz = dz > 0 ? 1 : -1;
		double ix = Math.abs(1 / dx), iy = Math.abs(1 / dy), iz = Math.abs(1 / dz); // infinito se paralelo ao eixo
		double tx = dx == 0 ? ix : (dx > 0 ? x + 1 - x0 : x0 - x) * ix;
		double ty = dy == 0 ? iy : (dy > 0 ? y + 1 - y0 : y0 - y) * iy;
		double tz = dz == 0 ? iz : (dz > 0 ? z + 1 - z0 : z0 - z) * iz;
		while (true) {
			if (opaque.at(x, y, z)) return false;
			if (left-- == 0) return true;
			if (tx <= ty && tx <= tz) {
				x += sx;
				tx += ix;
			} else if (ty <= tz) {
				y += sy;
				ty += iy;
			} else {
				z += sz;
				tz += iz;
			}
		}
	}

	private static int steps(double size) {
		return Math.max(1, (int) Math.ceil(size / SPACING));
	}

	private static double lerp(double min, double max, int i, int n) {
		return min + (max - min) * i / n;
	}

	private static int floor(double v) {
		return (int) Math.floor(v);
	}
}
