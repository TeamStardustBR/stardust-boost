package br.com.teamstardust.boost;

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
		int mobs = Integer.getInteger("stardust.bench.mobs", 0);
		for (int i = 0; i < mobs; i++) {
			double a = i * 2.399963, d = 4 + Math.sqrt(i) * 1.5; // espiral de Fermat em volta do jogador
			mc.player.connection.sendCommand(String.format(Locale.ROOT,
				"execute positioned ~%.1f ~ ~%.1f positioned over motion_blocking run summon minecraft:cow ~ ~ ~ {NoAI:1b}", Math.cos(a) * d, Math.sin(a) * d));
		}
	}
}
