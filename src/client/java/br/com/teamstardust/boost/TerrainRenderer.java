package br.com.teamstardust.boost;

import br.com.teamstardust.boost.pack.Shaders;
import br.com.teamstardust.boost.pack.TerrainFormat;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.opengl.GlBuffer;
import com.mojang.blaze3d.opengl.GlConst;
import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.nio.ByteBuffer;
import java.util.EnumMap;
import java.util.List;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import net.minecraft.SharedConstants;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.DynamicUniforms;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.lwjgl.opengl.ARBDrawIndirect;
import org.lwjgl.opengl.ARBMultiDrawIndirect;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.system.MemoryUtil;

/** Desenha o terreno com um desenho indireto por lote, em vez de um draw por seção e camada. */
public final class TerrainRenderer {
	public static final Identifier SHADER = Identifier.fromNamespaceAndPath("stardust-boost", "core/terrain");
	private static final ChunkSectionLayer[] LAYERS = ChunkSectionLayer.values();
	private static final int SECTION_ATTRIBUTE = 10, SECTION_BYTES = 16;
	private static final int USAGE = 8 | 32; // COPY_DST | VERTEX: sem mapear, o driver mantém na memória de vídeo

	/** Muda a cada alocação liberada ou refeita nos UberGpuBuffer; invalida o que as malhas guardaram. */
	public static volatile long epoch;
	/** Para o benchmark confirmar que o caminho indireto rodou. */
	static long indirectCalls, indirectCommands, sectionsTested, sectionsOutside;

	record Part(GpuBuffer vertexBuffer, GpuBuffer indexBuffer, VertexFormat.IndexType indexType, int indexCount, int firstIndex, int baseVertex, FaceGroups faces) {}

	/** {@code parts} tem um item por camada, ou é nulo se a seção não tem nada para desenhar. */
	public record Geometry(long epoch, Part[] parts) {}

	private static final EnumMap<ChunkSectionLayer, Int2ObjectOpenHashMap<List<RenderPass.Draw<GpuBufferSlice[]>>>> NO_GROUPS = new EnumMap<>(ChunkSectionLayer.class);
	private static final TerrainBatch[] batches = new TerrainBatch[LAYERS.length];
	private static RenderPipeline[] pipelines;
	private static Boolean supported;
	private static boolean warned;
	private static ByteBuffer scratch = MemoryUtil.memAlloc(1 << 16);
	private static GpuBuffer sectionBuffer, commandBuffer;
	private static GpuBufferSlice uniform;
	private static ChunkSectionsToRender current;
	private static int largestIndexCount, vao;

	private TerrainRenderer() {}

	/** @return null para o jogo montar o quadro do jeito original */
	public static ChunkSectionsToRender prepare(Matrix4fc modelView, ObjectArrayList<SectionRenderDispatcher.RenderSection> visible,
			SectionRenderDispatcher dispatcher) {
		current = null;
		Minecraft mc = Minecraft.getInstance();
		// com shader pack as malhas têm o vértice estendido, que só este caminho desenha
		boolean wanted = Shaders.active() || StardustBoost.enabled && StardustBoost.terrain && !(SharedConstants.DEBUG_HOTKEYS && mc.wireframe);
		if (!wanted || dispatcher == null || !supported() || !pipelinesValid()) {
			return null;
		}
		for (TerrainBatch batch : batches) batch.reset();
		largestIndexCount = 0;

		var encoder = RenderSystem.getDevice().createCommandEncoder();
		boolean hills = Hills.begin(visible.size());
		dispatcher.lock();
		try {
			dispatcher.uploadGlobalGeomBuffersToGPU();
			collect(visible, dispatcher, scratch(visible.size() * SECTION_BYTES), hills);
		} finally {
			dispatcher.unlock();
		}

		GpuTextureView atlas = mc.getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).getTextureView();
		int commands = 0;
		for (TerrainBatch batch : batches) commands += batch.commandCount();
		if (commands > 0) {
			sectionBuffer = upload(encoder, sectionBuffer, "Stardust sections");
			ByteBuffer out = scratch(commands * TerrainBatch.COMMAND_BYTES);
			for (TerrainBatch batch : batches) batch.write(out);
			commandBuffer = upload(encoder, commandBuffer, "Stardust commands");
			uniform = RenderSystem.getDynamicUniforms().writeChunkSections(new DynamicUniforms.ChunkSectionInfo(
				new Matrix4f(modelView), 0, 0, 0, 1, atlas.getWidth(0), atlas.getHeight(0)))[0];
			if (hills) {
				int opaque = batches[ChunkSectionLayer.SOLID.ordinal()].commandCount() + batches[ChunkSectionLayer.CUTOUT.ordinal()].commandCount();
				Hills.upload(encoder, uniform, opaque, commands);
			}
		}
		return current = new ChunkSectionsToRender(atlas, NO_GROUPS, 0, new GpuBufferSlice[0]);
	}

	/** Visíveis vêm de perto para longe. */
	private static void collect(ObjectArrayList<SectionRenderDispatcher.RenderSection> visible, SectionRenderDispatcher dispatcher, ByteBuffer sections,
			boolean hills) {
		long now = Util.getMillis();
		Camera mainCamera = Minecraft.getInstance().gameRenderer.getMainCamera();
		Vec3 camera = mainCamera.position();
		Frustum frustum = StardustBoost.view && steady() ? mainCamera.getCullFrustum() : null;
		int count = 0;
		for (int i = 0, n = visible.size(); i < n; i++) {
			var section = visible.get(i);
			SectionMesh mesh = section.getSectionMesh();
			if (!(mesh instanceof CompiledSectionMesh)) continue;
			CachedMesh cached = (CachedMesh) mesh;
			Geometry geometry = cached.stardust$geometry();
			if (geometry == null || geometry.epoch != epoch) cached.stardust$geometry(geometry = locate(mesh, dispatcher));
			Part[] parts = geometry.parts;
			if (parts == null) continue;
			var origin = section.getRenderOrigin();
			sectionsTested++;
			if (frustum != null && outside(frustum, camera, origin)) {
				sectionsOutside++;
				continue;
			}
			sections.putInt(origin.getX()).putInt(origin.getY()).putInt(origin.getZ()).putInt(Float.floatToRawIntBits(section.getVisibility(now)));
			if (hills) Hills.section(section.index, origin.getX(), origin.getY(), origin.getZ(), cached.stardust$bounds(), camera);
			for (int layer = 0; layer < parts.length; layer++) {
				Part p = parts[layer];
				if (p == null) continue;
				if (p.indexBuffer == null) largestIndexCount = Math.max(largestIndexCount, p.indexCount);
				if (p.faces == null || !StardustBoost.faces) {
					batches[layer].add(p.vertexBuffer, p.indexBuffer, p.indexType, p.indexCount, p.firstIndex, p.baseVertex, count);
					continue;
				}
				int mask = p.faces.visible((float) (camera.x - origin.getX()), (float) (camera.y - origin.getY()), (float) (camera.z - origin.getZ()));
				int[] start = p.faces.start();
				for (int g = 0; g < FaceGroups.COUNT; g++) {
					if ((mask >> g & 1) == 0) continue;
					int first = start[g];
					while (g + 1 < FaceGroups.COUNT && (mask >> g + 1 & 1) != 0) g++;
					int quads = start[g + 1] - first;
					if (quads > 0) batches[layer].add(p.vertexBuffer, null, null, quads * 6, 0, p.baseVertex + first * 4, count);
				}
			}
			count++;
		}
	}

	/** O tremor de dano e a distorção de náusea ou portal giram a imagem depois deste ponto. */
	private static boolean steady() {
		LocalPlayer player = Minecraft.getInstance().player;
		return player != null && player.hurtTime == 0 && !player.isDeadOrDying() && player.portalEffectIntensity == 0 && player.oPortalEffectIntensity == 0
			&& !player.hasEffect(MobEffects.NAUSEA);
	}

	/** O jogo recua o campo de visão e só refaz a lista ao girar alguns graus, então sobram seções fora da tela. */
	private static boolean outside(Frustum frustum, Vec3 camera, BlockPos origin) {
		double x = origin.getX() + 8 - camera.x, y = origin.getY() + 8 - camera.y, z = origin.getZ() + 8 - camera.z;
		// modelos podem sair da seção, e o balanço ao andar desloca e gira a imagem em menos de 1 grau
		double margin = 2 + 0.02 * Math.sqrt(x * x + y * y + z * z);
		return !frustum.isVisible(new AABB(origin.getX() - margin, origin.getY() - margin, origin.getZ() - margin,
			origin.getX() + 16 + margin, origin.getY() + 16 + margin, origin.getZ() + 16 + margin));
	}

	private static Geometry locate(SectionMesh mesh, SectionRenderDispatcher dispatcher) {
		long at = epoch;
		Part[] parts = null;
		for (ChunkSectionLayer layer : LAYERS) {
			var draw = mesh.getSectionDraw(layer);
			var slice = dispatcher.getRenderSectionSlice(mesh, layer);
			if (draw == null || slice == null || (draw.hasCustomIndexBuffer() && slice.indexBuffer() == null)) continue;
			boolean custom = draw.hasCustomIndexBuffer();
			if (parts == null) parts = new Part[LAYERS.length];
			parts[layer.ordinal()] = new Part(
				slice.vertexBuffer(),
				custom ? slice.indexBuffer() : null,
				custom ? draw.indexType() : null,
				draw.indexCount(),
				custom ? (int) (slice.indexBufferOffset() / draw.indexType().bytes) : 0,
				(int) (slice.vertexBufferOffset() / format(layer.pipeline().getVertexFormat()).getVertexSize()),
				custom ? null : ((CachedMesh) mesh).stardust$faces()[layer.ordinal()]);
		}
		return new Geometry(at, parts);
	}

	public static GpuBuffer sectionBuffer() {
		return sectionBuffer;
	}

	public static GpuBuffer commandBuffer() {
		return commandBuffer;
	}

	public static void countDraws(TerrainBatch batch) {
		indirectCalls += batch.runCount();
		indirectCommands += batch.commandCount();
	}

	public static boolean owns(ChunkSectionsToRender sections) {
		return sections == current;
	}

	public static void render(ChunkSectionLayerGroup group, GpuTextureView atlas, GpuSampler sampler) {
		if (group != ChunkSectionLayerGroup.OPAQUE || !Hills.active()) {
			pass(group, atlas, sampler, false);
			return;
		}
		Hills.first();
		pass(group, atlas, sampler, true);
		Hills.last();
		pass(group, atlas, sampler, false);
	}

	private static void pass(ChunkSectionLayerGroup group, GpuTextureView atlas, GpuSampler sampler, boolean boxes) {
		var quads = RenderSystem.getSequentialBuffer(VertexFormat.Mode.QUADS);
		GpuBuffer quadIndices = largestIndexCount == 0 ? null : quads.getBuffer(largestIndexCount);
		VertexFormat.IndexType quadType = largestIndexCount == 0 ? null : quads.type();
		RenderTarget target = group.outputTarget();

		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Stardust terrain " + group.label(),
				target.getColorTextureView(), OptionalInt.empty(), target.getDepthTextureView(), OptionalDouble.empty())) {
			RenderSystem.bindDefaultUniforms(pass);
			pass.bindTexture("Sampler0", atlas, sampler);
			pass.bindTexture("Sampler2", Minecraft.getInstance().gameRenderer.lightmap(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
			for (ChunkSectionLayer layer : group.layers()) {
				TerrainBatch batch = batches[layer.ordinal()];
				if (batch.commandCount() == 0) continue;
				pass.setPipeline(pipelines[layer.ordinal()]);
				pass.setUniform("ChunkSection", uniform);
				pass.drawMultipleIndexed(batch, quadIndices, quadType, List.of(), null);
			}
			if (boxes) {
				// o último pipeline do grupo fixa o estado de profundidade de que o teste parte
				pass.setPipeline(pipelines[ChunkSectionLayer.CUTOUT.ordinal()]);
				pass.setUniform("ChunkSection", uniform);
				pass.drawMultipleIndexed(TerrainBatch.BOXES, quadIndices, quadType, List.of(), null);
			}
		}
	}

	/** Chamado pelo encoder do OpenGL, já com programa, uniforms e texturas do passe vinculados. No Vulkan quem desenha é o passe. */
	public static void draw(TerrainBatch batch, GpuBuffer quadIndices, VertexFormat.IndexType quadType) {
		if (batch.boxes()) {
			Hills.glBoxes();
			return;
		}
		if (vao == 0) vao = GlStateManager._glGenVertexArrays();
		GlStateManager._glBindVertexArray(vao);
		GlStateManager._glBindBuffer(GL15C.GL_ARRAY_BUFFER, handle(sectionBuffer));
		GlStateManager._enableVertexAttribArray(SECTION_ATTRIBUTE);
		GlStateManager._vertexAttribIPointer(SECTION_ATTRIBUTE, 4, GL11C.GL_INT, SECTION_BYTES, 0);
		GL33C.glVertexAttribDivisor(SECTION_ATTRIBUTE, 1);
		GlStateManager._glBindBuffer(ARBDrawIndirect.GL_DRAW_INDIRECT_BUFFER, handle(commandBuffer));

		VertexFormat format = format(RenderPipelines.SOLID_TERRAIN.getVertexFormat()); // as três camadas usam o mesmo
		var elements = format.getElements();
		for (int r = 0; r < batch.runCount(); r++) {
			var run = batch.run(r);
			// reapontado a cada lote: os buffers mudam e um handle apagado pode ser reutilizado
			GlStateManager._glBindBuffer(GL15C.GL_ARRAY_BUFFER, handle(run.vertexBuffer));
			for (int i = 0; i < elements.size(); i++) {
				VertexFormatElement element = elements.get(i);
				GlStateManager._enableVertexAttribArray(i);
				if (!element.normalized() && element.type() != VertexFormatElement.Type.FLOAT) {
					GlStateManager._vertexAttribIPointer(i, element.count(), GlConst.toGl(element.type()), format.getVertexSize(), format.getOffset(element));
				} else {
					GlStateManager._vertexAttribPointer(i, element.count(), GlConst.toGl(element.type()), element.normalized(), format.getVertexSize(), format.getOffset(element));
				}
			}
			GlStateManager._glBindBuffer(GL15C.GL_ELEMENT_ARRAY_BUFFER, handle(run.indexBuffer == null ? quadIndices : run.indexBuffer));
			ARBMultiDrawIndirect.glMultiDrawElementsIndirect(GL11C.GL_TRIANGLES,
				GlConst.toGl(run.indexType == null ? quadType : run.indexType), run.offset, run.size(), TerrainBatch.COMMAND_BYTES);
		}
		GlStateManager._glBindBuffer(ARBDrawIndirect.GL_DRAW_INDIRECT_BUFFER, 0);
		countDraws(batch);
	}

	private static int handle(GpuBuffer buffer) {
		return ((GlBuffer) buffer).handle;
	}

	private static ByteBuffer scratch(int bytes) {
		if (scratch.capacity() < bytes) scratch = MemoryUtil.memRealloc(scratch, Mth.smallestEncompassingPowerOfTwo(bytes));
		return scratch.clear();
	}

	/** Envia o que foi escrito no rascunho. */
	private static GpuBuffer upload(CommandEncoder encoder, GpuBuffer buffer, String label) {
		scratch.flip();
		if (buffer == null || buffer.size() < scratch.remaining()) {
			if (buffer != null) buffer.close();
			buffer = RenderSystem.getDevice().createBuffer(() -> label, USAGE, scratch.capacity());
		}
		encoder.writeToBuffer(buffer.slice(0, scratch.remaining()), scratch);
		return buffer;
	}

	private static VertexFormat format(VertexFormat game) {
		return Shaders.active() ? TerrainFormat.FORMAT : game;
	}

	public static boolean supported() {
		if (supported == null) {
			String backend = RenderSystem.getDevice().getBackendName();
			// o nosso Vulkan exige desenho indireto para iniciar
			supported = backend.equals("Vulkan") || (backend.equals("OpenGL")
				&& GL.getCapabilities().GL_ARB_multi_draw_indirect && GL.getCapabilities().GL_ARB_base_instance);
			if (supported) {
				for (ChunkSectionLayer layer : LAYERS) {
					NO_GROUPS.put(layer, new Int2ObjectOpenHashMap<>());
					batches[layer.ordinal()] = new TerrainBatch(layer == ChunkSectionLayer.TRANSLUCENT);
				}
			} else {
				StardustBoost.LOGGER.info("Terreno próprio indisponível nesta GPU/backend; usando o do jogo.");
			}
		}
		return supported;
	}

	/** Não são registrados como estáticos: falha de compilação ali aborta o carregamento de recursos. */
	private static boolean pipelinesValid() {
		if (pipelines == null) {
			pipelines = new RenderPipeline[LAYERS.length];
			pipelines[ChunkSectionLayer.SOLID.ordinal()] = pipeline("solid_terrain").build();
			pipelines[ChunkSectionLayer.CUTOUT.ordinal()] = pipeline("cutout_terrain").withShaderDefine("ALPHA_CUTOUT", 0.5F).build();
			pipelines[ChunkSectionLayer.TRANSLUCENT.ordinal()] = pipeline("translucent_terrain")
				.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
				.withShaderDefine("ALPHA_CUTOUT", 0.01F)
				.build();
		}
		for (RenderPipeline pipeline : pipelines) {
			if (!RenderSystem.getDevice().precompilePipeline(pipeline, null).isValid()) {
				if (!warned) StardustBoost.LOGGER.warn("Shader de terreno inválido; usando o do jogo.");
				warned = true;
				return false;
			}
		}
		return true;
	}

	private static RenderPipeline.Builder pipeline(String name) {
		return RenderPipeline.builder(RenderPipelines.TERRAIN_SNIPPET)
			.withLocation(Identifier.fromNamespaceAndPath("stardust-boost", "pipeline/" + name))
			.withVertexShader(SHADER)
			.withFragmentShader(SHADER);
	}
}
