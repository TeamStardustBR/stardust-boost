package br.com.teamstardust.boost;

import br.com.teamstardust.boost.pack.Shaders;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

/** Só para desenvolvimento (scripts/bench.sh): abre um mundo fixo, mede, grava no log e fecha o jogo. */
final class AutoBench {
	private static final String WORLD = "stardust-bench";
	private static final int WARMUP_TICKS = 20 * 25;
	/** Onde a cena translúcida é montada, na frente da câmera (que olha para +z). */
	private static final String POOL = "~-1 ~-1 ~3 ~6 ~2 ~7";
	private static final int LOAD_PLACES = Integer.getInteger("stardust.bench.load", 0);
	private static final boolean SCENES = System.getProperty("stardust.bench.cenas") != null;
	private static int scene, sceneTicks;
	private static LoadBench load;
	private static boolean opened;
	private static int ticks, benchDoneAt;

	private AutoBench() {}

	static void register() {
		ClientTickEvents.END_CLIENT_TICK.register(AutoBench::tick);
	}

	private static void tick(Minecraft mc) {
		if (!opened && mc.screen instanceof TitleScreen title && mc.getOverlay() == null) {
			opened = true;
			if (mc.getLevelSource().levelExists(WORLD)) {
				mc.createWorldOpenFlows().openWorld(WORLD, mc::stop);
			} else {
				var settings = new LevelSettings(WORLD, GameType.SURVIVAL,
					new LevelSettings.DifficultySettings(Difficulty.PEACEFUL, false, false), true, WorldDataConfiguration.DEFAULT);
				mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(20261225L, true, false),
					WorldPresets::createNormalWorldDimensions, title);
			}
			return;
		}
		if (mc.player == null || mc.screen != null) return;
		ticks++;
		if (ticks == 40) prepareScene(mc);
		if (SCENES) {
			if (ticks >= WARMUP_TICKS / 2) scenes(mc);
			return;
		}
		if (LOAD_PLACES > 0) {
			if (ticks == 100) {
				command(mc, "gamemode spectator");
				load = new LoadBench(LOAD_PLACES);
			}
			return;
		}
		if (ticks == WARMUP_TICKS) {
			Benchmark.start(mc, Integer.getInteger("stardust.bench"), r -> {
				StardustBoost.LOGGER.info("BENCH api={} chunks={}", com.mojang.blaze3d.systems.RenderSystem.getDevice().getBackendName(), mc.levelRenderer.countRenderedSections());
				StardustBoost.LOGGER.info("BENCH sem: {}", r.off());
				StardustBoost.LOGGER.info("BENCH com: {}", r.on());
				StardustBoost.LOGGER.info("BENCH terreno: {} chamadas indiretas, {} comandos", TerrainRenderer.indirectCalls, TerrainRenderer.indirectCommands);
				StardustBoost.LOGGER.info("BENCH visao: {} secoes testadas, {} fora da tela", TerrainRenderer.sectionsTested, TerrainRenderer.sectionsOutside);
				StardustBoost.LOGGER.info("BENCH morros: {} quadros testados, {} leituras, {} comandos e {} faces escondidos por leitura, {} no fim", Hills.culledFrames,
					Hills.samples, Hills.hiddenCommands / Math.max(1, Hills.samples), Hills.hiddenQuads / Math.max(1, Hills.samples), Hills.on() ? "ligado" : "desligado");
				StardustBoost.LOGGER.info("BENCH entidades: {} testadas, {} puladas", EntityCulling.tested, EntityCulling.skipped);
				StardustBoost.LOGGER.info("BENCH ganho: {}%", String.format(Locale.ROOT, "%+.1f", r.gainPercent()));
				// translúcidos sobrepostos: tanque de água com paredes de vidro e duas paredes coloridas
				command(mc, "fill ~2 ~-1 ~3 ~6 ~1 ~7 glass");
				command(mc, "fill ~3 ~ ~4 ~5 ~1 ~6 water");
				command(mc, "fill ~0 ~ ~5 ~1 ~1 ~5 blue_stained_glass");
				command(mc, "fill ~-1 ~ ~7 ~1 ~2 ~7 red_stained_glass");
				mc.player.connection.sendCommand("summon minecraft:cow ~ ~1 ~6 {NoAI:1b,Glowing:1b}");
				command(mc, "tick freeze"); // nuvens, itens e água parados entre as duas capturas
				benchDoneAt = ticks;
			});
		}
		if (benchDoneAt > 0) compareImages(mc, ticks - benchDoneAt);
	}

	/** Mesma câmera com e sem o mod, com uma entidade brilhando, para conferir que a imagem não muda. */
	private static void compareImages(Minecraft mc, int t) {
		mc.player.setYRot(0);
		mc.player.setXRot(10);
		StardustBoost.measure(t < 60);
		if (t == 50) shot(mc, "com.png");
		if (t == 70) shot(mc, "sem.png");
		// o mundo é salvo: a piscina sai para a próxima medição partir da mesma cena
		if (t == 75) command(mc, "fill " + POOL + " air");
		if (t == 80) command(mc, "tick unfreeze");
		if (t == 90) mc.stop();
	}

	/** Capturas para conferir shader packs: cada cena são comandos, espera, captura. */
	private static final String[][] SCENE_LIST = {
		{"meio-dia", "200", "gamemode creative", "tp @s ~ ~14 ~ 0 15", "tick freeze"},
		{"entardecer", "60", "time set 12400", "tp @s ~ ~ ~ -90 5"},
		{"noite", "60", "time set 18000"},
		{"agua", "100", "time set noon", "tp @s ~ ~ ~ 0 25", "fill ~-6 ~-16 ~4 ~6 ~-9 ~16 glass", "fill ~-5 ~-15 ~5 ~5 ~-9 ~15 water",
			"tp @s ~ ~-5 ~ 0 35"},
		{"submerso", "60", "tp @s ~ ~-8 ~9 0 0"},
		{"mobs", "80", "tp @s ~ ~14 ~-9 0 30", "fill ~-4 ~-2 ~2 ~4 ~-2 ~9 stone", "summon cow ~-1 ~-1 ~5 {NoAI:1b}", "summon zombie ~2 ~-1 ~6 {NoAI:1b}",
			"setblock ~ ~-1 ~6 chest", "setblock ~1 ~-1 ~4 torch", "setblock ~-2 ~-1 ~4 oak_leaves"},
		{"nether", "300", "execute in minecraft:the_nether run tp @s 0 90 0 0 20", "gamemode spectator"},
		{"end", "300", "execute in minecraft:the_end run tp @s 100 90 0 90 20"},
		{"volta", "300", "execute in minecraft:overworld run tp @s 8 120 8 0 30", "gamemode creative"},
		{"recarga", "300", "#reload"},
		{"janela", "200", "#resize"},
	};

	private static void scenes(Minecraft mc) {
		// "1" = todas; outro número = só as primeiras
		int limit = Integer.getInteger("stardust.bench.cenas", 1);
		if (scene >= (limit <= 1 ? SCENE_LIST.length : Math.min(limit, SCENE_LIST.length))) {
			if (++sceneTicks == 20) mc.stop();
			return;
		}
		String[] current = SCENE_LIST[scene];
		int wait = Integer.parseInt(current[1]);
		mc.player.getAbilities().flying = true;
		// um comando a cada 10 ticks: os relativos precisam do teleporte anterior já aplicado
		int i = sceneTicks / 10 + 2;
		if (sceneTicks % 10 == 0 && i < current.length) {
			if (current[i].equals("#reload")) mc.reloadResourcePacks();
			else if (current[i].equals("#resize")) mc.getWindow().toggleFullScreen(); // o compositor ignora um tamanho pedido
			else command(mc, current[i]);
		}
		if (++sceneTicks < wait + current.length * 10 || mc.getOverlay() != null) return;
		shot(mc, current[0] + "-" + com.mojang.blaze3d.systems.RenderSystem.getDevice().getBackendName() + (Shaders.configuredPack() ? "" : "-sem") + ".png");
		StardustBoost.LOGGER.info("BENCH cena {}", current[0]);
		scene++;
		sceneTicks = 0;
	}

	private static void command(Minecraft mc, String command) {
		mc.player.connection.sendCommand(command);
	}

	private static void shot(Minecraft mc, String name) {
		Screenshot.grab(mc.gameDirectory, name, mc.getMainRenderTarget(), 1, message -> {});
	}

	static void onFrame(Minecraft mc) {
		if (load != null && mc.player != null && load.frame(mc)) {
			load = null;
			mc.stop();
		}
	}

	private static void prepareScene(Minecraft mc) {
		mc.debugEntries.setOverlayVisible(false); // F3 aberto inflaria o ganho do cache do HUD
		String[] commands = {
			"gamerule advance_time false", "gamerule advance_weather false", "gamerule spawn_mobs false",
			"time set noon", "weather clear", "kill @e[type=!player]",
			"clear @s", "give @s minecraft:diamond_sword", "give @s minecraft:torch 64", "give @s minecraft:bread 32",
		};
		for (String c : commands) mc.player.connection.sendCommand(c);
		if (System.getProperty("stardust.bench.sala") != null) { // sala fechada, com mobs e baús do lado de fora
			mc.player.connection.sendCommand("fill ~-3 ~-1 ~-3 ~3 ~3 ~3 minecraft:stone hollow");
			mc.player.connection.sendCommand("fill ~-10 ~ ~-10 ~10 ~ ~-6 minecraft:chest");
			mc.player.connection.sendCommand("fill ~-10 ~ ~6 ~10 ~ ~10 minecraft:chest");
		}
		if (System.getProperty("stardust.bench.baus") != null) { // depósito no alto: 1200 baús à vista, em fileiras, com duplos e do End
			mc.player.connection.sendCommand("execute in minecraft:overworld run tp @s 8.5 151 8.5 0 10");
			mc.player.connection.sendCommand("fill -17 150 -17 33 150 33 smooth_stone");
			for (int z = -16; z <= 32; z += 2) {
				String kind = z % 8 == 0 ? "ender_chest" : z % 8 == 4 ? "trapped_chest" : "chest";
				mc.player.connection.sendCommand("fill -16 151 " + z + " 32 151 " + z + " " + kind + "[facing=" + (z < 8 ? "south" : "north") + "]");
			}
			for (int x = -16; x < 32; x += 2) {
				mc.player.connection.sendCommand("setblock " + x + " 151 18 chest[facing=north,type=left]");
				mc.player.connection.sendCommand("setblock " + (x + 1) + " 151 18 chest[facing=north,type=right]");
			}
			mc.player.connection.sendCommand("fill 7 151 7 9 152 9 air");
		}
		String furniture = System.getProperty("stardust.bench.moveis");
		if (furniture != null) { // 1200 à vista, em fileiras; "strict" deixa meia cama e placa sem apoio no lugar
			List<String> kinds = furniture.equals("1") ? List.of("cama", "shulker", "placa", "branco") : List.of(furniture.split(","));
			String[] colors = {"red", "lime", "blue", "yellow", "purple"};
			mc.player.connection.sendCommand("execute in minecraft:overworld run tp @s 8.5 151 8.5 0 10");
			mc.player.connection.sendCommand("fill -17 150 -17 33 150 33 smooth_stone");
			for (int row = 0; row < 25; row++) {
				String color = colors[row % colors.length], z = " 151 " + (row * 2 - 16), next = " 151 " + (row * 2 - 15);
				switch (kinds.get(row % kinds.size())) {
					case "cama" -> {
						mc.player.connection.sendCommand("fill -16" + z + " 32" + z + " " + color + "_bed[facing=south,part=foot] strict");
						mc.player.connection.sendCommand("fill -16" + next + " 32" + next + " " + color + "_bed[facing=south,part=head] strict");
					}
					case "shulker" -> mc.player.connection.sendCommand("fill -16" + z + " 32" + z + " " + color + "_shulker_box strict");
					case "placa" -> mc.player.connection.sendCommand("fill -16" + z + " 32" + z
						+ " oak_sign[rotation=8]{front_text:{messages:[\"Stardust\",\"Loja\",\"64 Diamante\",\"C 10 : V 5\"]}} strict");
					default -> mc.player.connection.sendCommand("fill -16" + z + " 32" + z + " cherry_hanging_sign[rotation=6] strict");
				}
			}
			mc.player.connection.sendCommand("fill 7 151 7 9 152 9 air strict");
		}
		int mobs = Integer.getInteger("stardust.bench.mobs", 0);
		for (int i = 0; i < mobs; i++) {
			double a = i * 2.399963, d = 4 + Math.sqrt(i) * 1.5; // espiral de Fermat em volta do jogador
			mc.player.connection.sendCommand(String.format(Locale.ROOT,
				"execute positioned ~%.1f ~ ~%.1f positioned over motion_blocking run summon minecraft:cow ~ ~ ~ {NoAI:1b}", Math.cos(a) * d, Math.sin(a) * d));
		}
	}
}
