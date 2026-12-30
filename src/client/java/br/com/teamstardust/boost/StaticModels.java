package br.com.teamstardust.boost;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Transformation;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.EntityModelSet;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.blockentity.BedRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.ChestRenderer;
import net.minecraft.client.renderer.blockentity.HangingSignRenderer;
import net.minecraft.client.renderer.blockentity.ShulkerBoxRenderer;
import net.minecraft.client.renderer.blockentity.StandingSignRenderer;
import net.minecraft.client.renderer.blockentity.state.SignRenderState;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.sprite.SpriteId;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.data.AtlasIds;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.CeilingHangingSignBlock;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.HangingSignBlock;
import net.minecraft.world.level.block.PlainSignBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.WallHangingSignBlock;
import net.minecraft.world.level.block.WallSignBlock;
import net.minecraft.world.level.block.entity.BedBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.LidBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.state.properties.WoodType;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/**
 * Baús, camas, shulkers e placas parados entram na malha do terreno; os que se mexem ou estão sendo quebrados seguem pelo desenho do jogo.
 * A troca acontece junto com a malha da seção, então nunca aparecem dobrados nem somem. O texto parado das placas vai para SignTexts.
 */
public final class StaticModels {
	/** Placas cujo modelo já está na malha: levadas dos resultados da compilação para a malha. */
	public interface SignMesh {
		@Nullable Set<BlockEntity> stardust$signs();

		void stardust$signs(Set<BlockEntity> signs);
	}

	/** Nos resultados da compilação vão também as placas cujo texto o mod desenha, com ou sem texto agora. */
	public interface SignResults extends SignMesh {
		@Nullable List<SignBlockEntity> stardust$texts();

		void stardust$texts(List<SignBlockEntity> texts);
	}

	/** Estado de desenho de uma placa cujo modelo o terreno já desenha. */
	public interface SignState {
		boolean stardust$baked();

		void stardust$bake();
	}

	/** Quatro vértices de x, y, z, u, v (u e v de 0 a 1 na textura do modelo). */
	private record Face(float[] vertices, float nx, float ny, float nz) {}

	private record Model(Face[] faces, SpriteId sprite, ChunkSectionLayer layer) {}

	/** Trocado inteiro ao recarregar recursos: uma thread com o conjunto antigo não suja o novo. */
	private record Baked(EntityModelSet set, boolean christmas, Map<BlockState, Model> models) {}

	private static final float UV_INSET = 1 / 256f;
	private static volatile Baked baked;
	/** Blocos que o jogo deve desenhar, e se a tampa deve ficar aberta. Lido pelas threads de compilação. */
	private static final Map<BlockEntity, Boolean> MOVING = new ConcurrentHashMap<>();

	private StaticModels() {}

	private static boolean on() {
		return StardustBoost.enabled && StardustBoost.models;
	}

	public static void bake(BlockEntityRendererProvider.Context context) {
		baked = new Baked(context.entityModelSet(), ChestRenderer.xmasTextures(), new ConcurrentHashMap<>());
	}

	/** Modelos próprios: os do renderizador do jogo mudam de pose na thread de renderização. */
	private static Model build(Baked baked, Class<?> renderer, BlockState state, BlockEntity blockEntity) {
		EntityModelSet set = baked.set;
		if (renderer == ChestRenderer.class) {
			ChestType type = chestType(state);
			return model(set.bakeLayer(ChestRenderer.LAYERS.select(type)), ChestRenderer.modelTransformation(state.getValue(ChestBlock.FACING)),
				Sheets.chooseSprite(ChestRenderer.getChestMaterial(blockEntity, baked.christmas), type), ChunkSectionLayer.CUTOUT);
		}
		if (renderer == BedRenderer.class) { // o jogo desenha a cama sem descarte de alfa
			return model(set.bakeLayer(switch (state.getValue(BedBlock.PART)) {
				case HEAD -> ModelLayers.BED_HEAD;
				case FOOT -> ModelLayers.BED_FOOT;
			}), BedRenderer.modelTransform(state.getValue(BedBlock.FACING)), Sheets.getBedSprite(((BedBlockEntity) blockEntity).getColor()), ChunkSectionLayer.SOLID);
		}
		if (renderer == ShulkerBoxRenderer.class) { // a pose inicial do modelo é a fechada
			var color = ((ShulkerBoxBlockEntity) blockEntity).getColor();
			return model(set.bakeLayer(ModelLayers.SHULKER_BOX), ShulkerBoxRenderer.modelTransform(state.getValueOrElse(ShulkerBoxBlock.FACING, Direction.UP)),
				color == null ? Sheets.DEFAULT_SHULKER_TEXTURE_LOCATION : Sheets.getShulkerBoxSprite(color), ChunkSectionLayer.CUTOUT);
		}
		WoodType wood = SignBlock.getWoodType(state.getBlock());
		if (renderer == StandingSignRenderer.class) {
			return model(StandingSignRenderer.createSignModel(set, wood, PlainSignBlock.getAttachmentPoint(state)).root(), transformations(state, false).body(),
				Sheets.getSignSprite(wood), ChunkSectionLayer.CUTOUT);
		}
		return model(HangingSignRenderer.createSignModel(set, wood, HangingSignBlock.getAttachmentPoint(state)).root(), transformations(state, true).body(),
			Sheets.getHangingSignSprite(wood), ChunkSectionLayer.CUTOUT);
	}

	static SignRenderState.SignTransformations transformations(BlockState state, boolean hanging) {
		if (hanging) {
			return state.getBlock() instanceof WallHangingSignBlock
				? HangingSignRenderer.TRANSFORMATIONS.wallTransformation(state.getValue(WallHangingSignBlock.FACING))
				: HangingSignRenderer.TRANSFORMATIONS.freeTransformations(state.getValue(CeilingHangingSignBlock.ROTATION));
		}
		return state.getBlock() instanceof WallSignBlock
			? StandingSignRenderer.TRANSFORMATIONS.wallTransformation(state.getValue(WallSignBlock.FACING))
			: StandingSignRenderer.TRANSFORMATIONS.freeTransformations(state.getValue(StandingSignBlock.ROTATION));
	}

	private static Model model(ModelPart root, Transformation transformation, SpriteId sprite, ChunkSectionLayer layer) {
		List<Face> list = new ArrayList<>();
		PoseStack pose = new PoseStack();
		pose.mulPose(transformation);
		root.visit(pose, (at, path, index, cube) -> {
			for (ModelPart.Polygon polygon : cube.polygons) {
				float[] v = new float[20];
				float midU = 0, midV = 0;
				for (ModelPart.Vertex vertex : polygon.vertices()) {
					midU += vertex.u() / 4;
					midV += vertex.v() / 4;
				}
				for (int i = 0; i < 4; i++) {
					ModelPart.Vertex vertex = polygon.vertices()[i];
					Vector3f p = at.pose().transformPosition(vertex.worldX(), vertex.worldY(), vertex.worldZ(), new Vector3f());
					// a rotação deixa restos de arredondamento, e o corte de faces de costas exige planos exatos
					v[i * 5] = snap(p.x);
					v[i * 5 + 1] = snap(p.y);
					v[i * 5 + 2] = snap(p.z);
					// um pouco para dentro: na borda exata o terreno mistura o pixel vizinho e deixa uma linha
					v[i * 5 + 3] = vertex.u() + (midU - vertex.u()) * UV_INSET;
					v[i * 5 + 4] = vertex.v() + (midV - vertex.v()) * UV_INSET;
				}
				Vector3f n = at.transformNormal(polygon.normal(), new Vector3f()).normalize();
				list.add(new Face(v, n.x, n.y, n.z));
				// cubo sem espessura (correntes): o jogo não corta as costas e o terreno corta
				if (cube.minX == cube.maxX && polygon.normal().x() != 0 || cube.minY == cube.maxY && polygon.normal().y() != 0
						|| cube.minZ == cube.maxZ && polygon.normal().z() != 0) {
					list.add(new Face(reversed(v), -n.x, -n.y, -n.z));
				}
			}
		});
		return new Model(list.toArray(Face[]::new), sprite, layer);
	}

	/** Os mesmos vértices no sentido contrário, mantendo a diagonal do quadrado. */
	static float[] reversed(float[] v) {
		float[] out = new float[20];
		for (int i = 0; i < 4; i++) System.arraycopy(v, (4 - i) % 4 * 5, out, i * 5, 5);
		return out;
	}

	private static float snap(float v) {
		return Math.round(v * 4096) / 4096f;
	}

	private static ChestType chestType(BlockState state) {
		return state.hasProperty(ChestBlock.TYPE) ? state.getValue(ChestBlock.TYPE) : ChestType.SINGLE;
	}

	/** Na thread de compilação. @return false se o jogo deve desenhar este bloco (na placa que ele ainda escreve, só o texto) */
	public static boolean mesh(BlockEntityRenderDispatcher dispatcher, RenderSectionRegion region, SignResults results, BlockPos pos, BlockState state,
			BlockEntity blockEntity, Function<ChunkSectionLayer, BufferBuilder> layers) {
		Baked current = baked;
		if (!on() || current == null || MOVING.containsKey(blockEntity) || !blockEntity.getType().isValid(state)) return false;
		var renderer = dispatcher.getRenderer(blockEntity);
		if (renderer == null) return false;
		Class<?> kind = renderer.getClass();
		if (kind != ChestRenderer.class && kind != BedRenderer.class && kind != ShulkerBoxRenderer.class && kind != StandingSignRenderer.class
				&& kind != HangingSignRenderer.class) return false;

		int light = LevelRenderer.getLightCoords(region, pos);
		if (kind == ChestRenderer.class && chestType(state) != ChestType.SINGLE) { // as duas metades abrem juntas e dividem a luz
			BlockPos otherPos = ChestBlock.getConnectedBlockPos(pos, state);
			BlockState other = region.getBlockState(otherPos);
			if (other.is(state.getBlock()) && other.getValue(ChestBlock.TYPE) == chestType(state).getOpposite() && other.getValue(ChestBlock.FACING) == state.getValue(ChestBlock.FACING)) {
				BlockEntity half = region.getBlockEntity(otherPos);
				if (half == null || MOVING.containsKey(half)) return false;
				light = LightCoordsUtil.max(light, LevelRenderer.getLightCoords(region, otherPos));
			}
		} else if (kind == BedRenderer.class) {
			BlockPos otherPos = pos.relative(BedBlock.getConnectedDirection(state));
			BlockState other = region.getBlockState(otherPos);
			if (other.is(state.getBlock()) && other.getValue(BedBlock.PART) != state.getValue(BedBlock.PART) && other.getValue(BedBlock.FACING) == state.getValue(BedBlock.FACING)) {
				light = LightCoordsUtil.max(light, LevelRenderer.getLightCoords(region, otherPos));
			}
		}
		Model model = current.models.computeIfAbsent(state, key -> build(current, kind, key, blockEntity));
		var atlas = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.BLOCKS);
		var sprite = atlas.getSprite(model.sprite.texture());
		if (sprite == atlas.missingSprite()) return false; // um pacote de recursos tirou a textura do lugar de sempre

		boolean nether = region.cardinalLighting() == CardinalLighting.NETHER;
		int x = SectionPos.sectionRelative(pos.getX()), y = SectionPos.sectionRelative(pos.getY()), z = SectionPos.sectionRelative(pos.getZ());
		BufferBuilder builder = layers.apply(model.layer);
		for (Face face : model.faces) {
			int color = 0xFF000000 | Math.round(shade(face.nx, face.ny, face.nz, nether) * 255) * 0x10101;
			float[] v = face.vertices;
			for (int i = 0; i < 20; i += 5) {
				builder.addVertex(x + v[i], y + v[i + 1], z + v[i + 2], color, sprite.getU(v[i + 3]), sprite.getV(v[i + 4]), OverlayTexture.NO_OVERLAY, light,
					face.nx, face.ny, face.nz);
			}
		}
		if (blockEntity instanceof SignBlockEntity sign) {
			if (SignTexts.gameDraws(sign)) {
				Set<BlockEntity> signs = results.stardust$signs();
				if (signs == null) results.stardust$signs(signs = new HashSet<>());
				signs.add(sign);
				return false;
			}
			if (SignTexts.enabled()) {
				List<SignBlockEntity> texts = results.stardust$texts();
				if (texts == null) results.stardust$texts(texts = new ArrayList<>());
				texts.add(sign);
			}
		}
		return true;
	}

	/** Só quem passa a desenhar o texto muda a malha; servidores animam placas, e isso não pode remontar a seção. */
	public static void signLoaded(SignBlockEntity sign, boolean gameDrew) {
		if (SignTexts.gameDraws(sign) != gameDrew) dirty(sign.getBlockPos());
		else SignTexts.changed();
	}

	/** A luz direcional que o jogo dá às entidades (Lighting.updateLevel e light.glsl), que o terreno não calcula. */
	static float shade(float nx, float ny, float nz, boolean nether) {
		float length = (float) Math.sqrt(0.2 * 0.2 + 1 + 0.7 * 0.7);
		float first = (0.2f * nx + ny - 0.7f * nz) / length;
		float second = (-0.2f * nx + (nether ? -ny : ny) + 0.7f * nz) / length;
		return Math.min(1, (Math.max(0, first) + Math.max(0, second)) * 0.6f + 0.4f);
	}

	/** Tampa abrindo ou fechando. No mundo local o servidor chama o mesmo método na thread dele: só o cliente interessa. */
	public static void lid(BlockEntity blockEntity, boolean open) {
		if (blockEntity.getLevel() == null || !blockEntity.getLevel().isClientSide()) return;
		if (MOVING.put(blockEntity, open) == null) dirty(blockEntity.getBlockPos());
	}

	private static boolean handled(BlockEntity blockEntity) {
		return blockEntity instanceof LidBlockEntity || blockEntity instanceof BedBlockEntity || blockEntity instanceof ShulkerBoxBlockEntity
			|| blockEntity instanceof SignBlockEntity;
	}

	/** Rachaduras são desenhadas sobre o modelo do jogo. */
	public static void cracked(BlockPos pos) {
		var level = Minecraft.getInstance().level;
		if (level == null) return;
		BlockEntity blockEntity = level.getBlockEntity(pos);
		if (blockEntity != null && handled(blockEntity) && MOVING.putIfAbsent(blockEntity, false) == null) dirty(pos);
	}

	private static boolean closed(BlockEntity blockEntity) {
		if (blockEntity instanceof LidBlockEntity lid) return lid.getOpenNess(0) == 0 && lid.getOpenNess(1) == 0;
		if (blockEntity instanceof ShulkerBoxBlockEntity shulker) return shulker.getProgress(0) == 0 && shulker.getProgress(1) == 0;
		return true;
	}

	/** No fim do tick: quem já fechou volta para o terreno. */
	static void tick(Minecraft mc) {
		MOVING.forEach((blockEntity, open) -> {
			if (blockEntity.isRemoved() || blockEntity.getLevel() != mc.level) {
				MOVING.remove(blockEntity);
			} else if (!open && closed(blockEntity) && !mc.levelRenderer.destructionProgress.containsKey(blockEntity.getBlockPos().asLong())) {
				MOVING.remove(blockEntity);
				dirty(blockEntity.getBlockPos());
			}
		});
	}

	/** A metade ao lado pode estar em outra seção, e setBlocksDirty já inclui os vizinhos. */
	private static void dirty(BlockPos pos) {
		Minecraft.getInstance().levelRenderer.setBlocksDirty(pos.getX(), pos.getY(), pos.getZ(), pos.getX(), pos.getY(), pos.getZ());
	}

	/** Depois de ligar ou desligar no benchmark. @return se alguma seção precisa ser remontada */
	static boolean refresh() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null || mc.player == null) return false;
		boolean any = false;
		int radius = mc.options.getEffectiveRenderDistance() + 1, cx = mc.player.chunkPosition().x(), cz = mc.player.chunkPosition().z();
		for (int x = cx - radius; x <= cx + radius; x++) {
			for (int z = cz - radius; z <= cz + radius; z++) {
				var chunk = mc.level.getChunkSource().getChunkNow(x, z);
				if (chunk == null) continue;
				for (int i = 0; i < chunk.getSectionsCount(); i++) {
					if (!chunk.getSection(i).maybeHas(state -> state.getBlock() instanceof LeavesBlock)) continue;
					mc.levelRenderer.setSectionDirty(x, chunk.getSectionYFromSectionIndex(i), z);
					any = true;
				}
				for (BlockEntity blockEntity : chunk.getBlockEntities().values()) {
					if (!handled(blockEntity)) continue;
					mc.levelRenderer.setSectionDirty(x, SectionPos.blockToSectionCoord(blockEntity.getBlockPos().getY()), z);
					any = true;
				}
			}
		}
		return any;
	}
}
