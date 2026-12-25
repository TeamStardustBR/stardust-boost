package br.com.teamstardust.boost;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.vertex.VertexFormat;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.nio.ByteBuffer;
import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * Comandos indiretos de uma camada, agrupados por buffers. É uma Collection vazia para atravessar
 * {@code drawMultipleIndexed} até o encoder, que a reconhece.
 */
public final class TerrainBatch extends AbstractCollection<RenderPass.Draw<Object>> {
	/** DrawElementsIndirectCommand: count, instanceCount, firstIndex, baseVertex, baseInstance. */
	public static final int COMMAND_BYTES = 20;

	public static final class Run {
		GpuBuffer vertexBuffer, indexBuffer; // indexBuffer nulo = índice sequencial do jogo
		VertexFormat.IndexType indexType;
		/** count, firstIndex, baseVertex, seção */
		final IntArrayList commands = new IntArrayList();
		int offset;

		public int size() {
			return commands.size() / 4;
		}

		public GpuBuffer vertexBuffer() {
			return vertexBuffer;
		}

		public GpuBuffer indexBuffer() {
			return indexBuffer;
		}

		public VertexFormat.IndexType indexType() {
			return indexType;
		}

		public int offset() {
			return offset;
		}
	}

	/** Sem comandos: pede ao encoder o desenho das caixas do corte atrás dos morros. */
	static final TerrainBatch BOXES = new TerrainBatch(false);

	public boolean boxes() {
		return this == BOXES;
	}

	private final boolean backToFront;
	private final List<Run> runs = new ArrayList<>(); // reaproveitados entre quadros
	private int used, count;

	TerrainBatch(boolean backToFront) {
		this.backToFront = backToFront;
	}

	void reset() {
		for (int i = 0; i < used; i++) {
			runs.get(i).vertexBuffer = runs.get(i).indexBuffer = null;
			runs.get(i).commands.clear();
		}
		used = count = 0;
	}

	/** Chamado de perto para longe. No translúcido só o último grupo serve, para não mudar a ordem. */
	void add(GpuBuffer vertexBuffer, GpuBuffer indexBuffer, VertexFormat.IndexType indexType, int indexCount, int firstIndex, int baseVertex, int section) {
		Run run = null;
		for (int i = used - 1; i >= 0 && run == null; i--) {
			Run r = runs.get(i);
			if (r.vertexBuffer == vertexBuffer && r.indexBuffer == indexBuffer && r.indexType == indexType) run = r;
			else if (backToFront) break;
		}
		if (run == null) {
			if (used == runs.size()) runs.add(new Run());
			run = runs.get(used++);
			run.vertexBuffer = vertexBuffer;
			run.indexBuffer = indexBuffer;
			run.indexType = indexType;
		}
		run.commands.add(indexCount);
		run.commands.add(firstIndex);
		run.commands.add(baseVertex);
		run.commands.add(section);
		count++;
	}

	int commandCount() {
		return count;
	}

	public int runCount() {
		return used;
	}

	/** Grupos e comandos na ordem de desenho: invertida no translúcido. */
	public Run run(int i) {
		return runs.get(backToFront ? used - 1 - i : i);
	}

	void write(ByteBuffer out) {
		for (int i = 0; i < used; i++) {
			Run run = run(i);
			run.offset = out.position();
			for (int c = 0, n = run.size(); c < n; c++) {
				int at = 4 * (backToFront ? n - 1 - c : c);
				IntArrayList v = run.commands;
				out.putInt(v.getInt(at)).putInt(1).putInt(v.getInt(at + 1)).putInt(v.getInt(at + 2)).putInt(v.getInt(at + 3));
			}
		}
	}

	@Override
	public Iterator<RenderPass.Draw<Object>> iterator() {
		return Collections.emptyIterator();
	}

	@Override
	public int size() {
		return 0;
	}
}
