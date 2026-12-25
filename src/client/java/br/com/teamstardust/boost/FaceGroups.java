package br.com.teamstardust.boost;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * Faces de uma malha agrupadas por direção, para não enviar à GPU as que estão de costas para a câmera.
 *
 * @param start primeira face de cada grupo na ordem de {@link #NX}.., com o total no fim
 * @param plane por grupo com direção, o plano (relativo à seção) da face que mais tempo fica visível
 */
public record FaceGroups(int[] start, float[] plane) {
	// ordem escolhida para os grupos visíveis juntos costumarem ser vizinhos e virarem um só comando
	static final int NX = 0, NZ = 1, PY = 2, NONE = 3, PX = 4, PZ = 5, NY = 6, COUNT = 7;
	private static final int[] NEGATIVE = {NX, NY, NZ}, POSITIVE = {PX, PY, PZ};
	/** O balanço ao andar desloca o olho sem mudar a posição da câmera. */
	private static final float MARGIN = 1;

	/** Reordena as faces no próprio buffer, mantendo a ordem original dentro de cada grupo. */
	public static FaceGroups sort(ByteBuffer buffer, int vertexSize, int quads) {
		ByteBuffer vertices = buffer.duplicate().order(ByteOrder.nativeOrder());
		int base = vertices.position(), quadSize = vertexSize * 4;
		byte[] group = new byte[quads];
		int[] start = new int[COUNT + 1];
		float[] plane = new float[COUNT];
		Arrays.fill(plane, Float.NaN);
		for (int q = 0; q < quads; q++) {
			int g = classify(vertices, base + q * quadSize, vertexSize, plane);
			group[q] = (byte) g;
			start[g + 1]++;
		}
		for (int g = 0; g < COUNT; g++) start[g + 1] += start[g];

		byte[] original = new byte[quads * quadSize];
		vertices.get(base, original);
		int[] next = start.clone();
		for (int q = 0; q < quads; q++) vertices.put(base + next[group[q]]++ * quadSize, original, q * quadSize, quadSize);
		return new FaceGroups(start, plane);
	}

	/**
	 * Amplia {@code bounds} ({@code null} = vazia) para conter os vértices: modelos podem sair do cubo da seção.
	 *
	 * @return mínimos em x, y, z e depois os máximos
	 */
	public static float[] bounds(float[] bounds, ByteBuffer buffer, int vertexSize, int vertices) {
		ByteBuffer v = buffer.duplicate().order(ByteOrder.nativeOrder());
		if (bounds == null && vertices > 0) {
			float inf = Float.POSITIVE_INFINITY;
			bounds = new float[] {inf, inf, inf, -inf, -inf, -inf};
		}
		for (int i = 0; i < vertices; i++) {
			for (int axis = 0; axis < 3; axis++) {
				float p = coordinate(v, v.position() + i * vertexSize, vertexSize, 0, axis);
				bounds[axis] = Math.min(bounds[axis], p);
				bounds[axis + 3] = Math.max(bounds[axis + 3], p);
			}
		}
		return bounds;
	}

	private static int classify(ByteBuffer v, int at, int vertexSize, float[] plane) {
		for (int axis = 0; axis < 3; axis++) {
			float p = coordinate(v, at, vertexSize, 0, axis);
			if (p != coordinate(v, at, vertexSize, 1, axis) || p != coordinate(v, at, vertexSize, 2, axis) || p != coordinate(v, at, vertexSize, 3, axis)) continue;
			int a = (axis + 1) % 3, b = (axis + 2) % 3;
			float normal = (coordinate(v, at, vertexSize, 2, a) - coordinate(v, at, vertexSize, 0, a)) * (coordinate(v, at, vertexSize, 3, b) - coordinate(v, at, vertexSize, 1, b))
				- (coordinate(v, at, vertexSize, 2, b) - coordinate(v, at, vertexSize, 0, b)) * (coordinate(v, at, vertexSize, 3, a) - coordinate(v, at, vertexSize, 1, a));
			if (normal > 0) {
				int g = POSITIVE[axis];
				if (!(plane[g] <= p)) plane[g] = p;
				return g;
			}
			if (normal < 0) {
				int g = NEGATIVE[axis];
				if (!(plane[g] >= p)) plane[g] = p;
				return g;
			}
		}
		return NONE;
	}

	private static float coordinate(ByteBuffer v, int at, int vertexSize, int vertex, int axis) {
		return v.getFloat(at + vertex * vertexSize + axis * 4);
	}

	/** @return um bit por grupo que pode aparecer para uma câmera nesta posição relativa à seção */
	int visible(float x, float y, float z) {
		int mask = 1 << NONE;
		if (x < plane[NX] + MARGIN) mask |= 1 << NX;
		if (y < plane[NY] + MARGIN) mask |= 1 << NY;
		if (z < plane[NZ] + MARGIN) mask |= 1 << NZ;
		if (x > plane[PX] - MARGIN) mask |= 1 << PX;
		if (y > plane[PY] - MARGIN) mask |= 1 << PY;
		if (z > plane[PZ] - MARGIN) mask |= 1 << PZ;
		return mask;
	}
}
