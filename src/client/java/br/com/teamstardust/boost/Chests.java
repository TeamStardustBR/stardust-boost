package br.com.teamstardust.boost;

import br.com.teamstardust.boost.pack.Shaders;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.ChestRenderer;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.data.AtlasIds;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.LidBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import org.joml.Vector3f;

/**
 * Baús fechados entram na malha do terreno; os que se mexem ou estão sendo quebrados seguem pelo desenho do jogo.
 * A troca acontece junto com a malha da seção, então nunca aparecem dobrados nem somem.
 * shortcut: com shader pack todos seguem pelo jogo, incluir quando o vértice estendido levar o id de entidade de bloco.
 */
public final class Chests {
	/** Quatro vértices de x, y, z, u, v (u e v de 0 a 1 na textura do baú). */
	private record Face(float[] vertices, float nx, float ny, float nz) {}

	/** Por {@link ChestType} e direção. Trocado inteiro ao recarregar recursos. */
	private static volatile Face[][] faces;
	private static volatile boolean christmas;
	/** Baús que o jogo deve desenhar, e se a tampa deve ficar aberta. Lido pelas threads de compilação. */
	private static final Map<BlockEntity, Boolean> MOVING = new ConcurrentHashMap<>();

	private Chests() {}

	private static boolean on() {
		return StardustBoost.enabled && StardustBoost.chests && !Shaders.configuredPack();
	}

	/** Modelos próprios: os do renderizador do jogo mudam de pose na thread de renderização. */
	public static void bake(BlockEntityRendererProvider.Context context) {
		Face[][] baked = new Face[ChestType.values().length * 4][];
		for (ChestType type : ChestType.values()) {
			ModelPart model = context.bakeLayer(ChestRenderer.LAYERS.select(type));
			for (Direction facing : Direction.Plane.HORIZONTAL) {
				List<Face> list = new ArrayList<>();
				PoseStack pose = new PoseStack();
				pose.mulPose(ChestRenderer.modelTransformation(facing));
				model.visit(pose, (at, path, index, cube) -> {
					for (ModelPart.Polygon polygon : cube.polygons) {
						float[] v = new float[20];
						for (int i = 0; i < 4; i++) {
							ModelPart.Vertex vertex = polygon.vertices()[i];
							Vector3f p = at.pose().transformPosition(vertex.worldX(), vertex.worldY(), vertex.worldZ(), new Vector3f());
							// a rotação deixa restos de arredondamento, e o corte de faces de costas exige planos exatos
							v[i * 5] = snap(p.x);
							v[i * 5 + 1] = snap(p.y);
							v[i * 5 + 2] = snap(p.z);
							v[i * 5 + 3] = vertex.u();
							v[i * 5 + 4] = vertex.v();
						}
						Vector3f n = at.transformNormal(polygon.normal(), new Vector3f());
						list.add(new Face(v, n.x, n.y, n.z));
					}
				});
				baked[index(type, facing)] = list.toArray(Face[]::new);
			}
		}
		christmas = ChestRenderer.xmasTextures();
		faces = baked;
	}

	private static float snap(float v) {
		return Math.round(v * 4096) / 4096f;
	}

	private static int index(ChestType type, Direction facing) {
		return type.ordinal() * 4 + facing.get2DDataValue();
	}

	/** Na thread de compilação. @return false se o jogo deve desenhar este bloco */
	public static boolean mesh(BlockEntityRenderDispatcher dispatcher, RenderSectionRegion region, BlockPos pos, BlockState state, BlockEntity chest,
			Supplier<BufferBuilder> layer) {
		Face[][] baked = faces;
		if (!on() || baked == null || MOVING.containsKey(chest)) return false;
		var renderer = dispatcher.getRenderer(chest);
		if (renderer == null || renderer.getClass() != ChestRenderer.class) return false;

		ChestType type = state.hasProperty(ChestBlock.TYPE) ? state.getValue(ChestBlock.TYPE) : ChestType.SINGLE;
		int light = LevelRenderer.getLightCoords(region, pos);
		if (type != ChestType.SINGLE) { // as duas metades abrem juntas e dividem a luz
			BlockPos otherPos = ChestBlock.getConnectedBlockPos(pos, state);
			BlockState other = region.getBlockState(otherPos);
			if (other.is(state.getBlock()) && other.getValue(ChestBlock.TYPE) == type.getOpposite() && other.getValue(ChestBlock.FACING) == state.getValue(ChestBlock.FACING)) {
				BlockEntity half = region.getBlockEntity(otherPos);
				if (half == null || MOVING.containsKey(half)) return false;
				light = LightCoordsUtil.max(light, LevelRenderer.getLightCoords(region, otherPos));
			}
		}
		var atlas = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.BLOCKS);
		var sprite = atlas.getSprite(Sheets.chooseSprite(ChestRenderer.getChestMaterial(chest, christmas), type).texture());
		if (sprite == atlas.missingSprite()) return false; // um pacote de recursos tirou a textura do lugar de sempre

		boolean nether = region.cardinalLighting() == CardinalLighting.NETHER;
		int x = SectionPos.sectionRelative(pos.getX()), y = SectionPos.sectionRelative(pos.getY()), z = SectionPos.sectionRelative(pos.getZ());
		BufferBuilder builder = layer.get();
		for (Face face : baked[index(type, state.getValue(ChestBlock.FACING))]) {
			int color = 0xFF000000 | Math.round(shade(face.nx, face.ny, face.nz, nether) * 255) * 0x10101;
			float[] v = face.vertices;
			for (int i = 0; i < 20; i += 5) {
				builder.addVertex(x + v[i], y + v[i + 1], z + v[i + 2], color, sprite.getU(v[i + 3]), sprite.getV(v[i + 4]), OverlayTexture.NO_OVERLAY, light,
					face.nx, face.ny, face.nz);
			}
		}
		return true;
	}

	/** A luz direcional que o jogo dá às entidades (Lighting.updateLevel e light.glsl), que o terreno não calcula. */
	static float shade(float nx, float ny, float nz, boolean nether) {
		float length = (float) Math.sqrt(0.2 * 0.2 + 1 + 0.7 * 0.7);
		float first = (0.2f * nx + ny - 0.7f * nz) / length;
		float second = (-0.2f * nx + (nether ? -ny : ny) + 0.7f * nz) / length;
		return Math.min(1, (Math.max(0, first) + Math.max(0, second)) * 0.6f + 0.4f);
	}

	/** Tampa abrindo ou fechando. No mundo local o servidor chama o mesmo método na thread dele: só o cliente interessa. */
	public static void lid(BlockEntity chest, boolean open) {
		if (chest.getLevel() == null || !chest.getLevel().isClientSide()) return;
		if (MOVING.put(chest, open) == null) dirty(chest.getBlockPos());
	}

	/** Rachaduras são desenhadas sobre o modelo do jogo. */
	public static void cracked(BlockPos pos) {
		var level = Minecraft.getInstance().level;
		if (level != null && level.getBlockEntity(pos) instanceof LidBlockEntity lid && MOVING.putIfAbsent((BlockEntity) lid, false) == null) dirty(pos);
	}

	/** No fim do tick: quem já fechou volta para o terreno. */
	static void tick(Minecraft mc) {
		MOVING.forEach((chest, open) -> {
			if (chest.isRemoved() || chest.getLevel() != mc.level) {
				MOVING.remove(chest);
			} else if (!open && ((LidBlockEntity) chest).getOpenNess(0) == 0 && ((LidBlockEntity) chest).getOpenNess(1) == 0
					&& !mc.levelRenderer.destructionProgress.containsKey(chest.getBlockPos().asLong())) {
				MOVING.remove(chest);
				dirty(chest.getBlockPos());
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
				for (BlockEntity blockEntity : chunk.getBlockEntities().values()) {
					if (!(blockEntity instanceof LidBlockEntity)) continue;
					mc.levelRenderer.setSectionDirty(x, SectionPos.blockToSectionCoord(blockEntity.getBlockPos().getY()), z);
					any = true;
				}
			}
		}
		return any;
	}
}
