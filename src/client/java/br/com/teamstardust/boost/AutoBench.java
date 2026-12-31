package br.com.teamstardust.boost;

import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ColorParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.RandomSource;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import net.minecraft.resources.Identifier;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.Heightmap;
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
	private static final boolean PARTICLES = System.getProperty("stardust.bench.particulas") != null;
	private static final RandomSource RANDOM = RandomSource.create(20261230L);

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
		// a tela de vídeo aberta por uma cena não para as cenas
		if (mc.player == null || mc.screen != null && !(SCENES && mc.screen instanceof GraphicsScreen)) return;
		ticks++;
		if (ticks == 40) prepareScene(mc);
		// com o tick congelado nada entraria no motor e a fila cresceria sem parar
		if (PARTICLES && ticks > 40 && benchDoneAt == 0) spawnParticles(mc);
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

	/** Capturas para comparar imagens: cada cena são comandos, espera, captura. */
	private static final String[][] SCENE_LIST = {
		// palco de pedra no alto: as cenas seguintes trocam o que está sobre ele
		{"palco", "300", "execute in minecraft:overworld run tp @s 8 154 4 0 30", "gamemode creative", "time set noon", "weather clear",
			"kill @e[type=!player]", "fill -20 150 -20 36 150 36 smooth_stone", "fill 4 151 16 4 156 16 oak_log", "fill 2 157 14 6 158 18 oak_leaves[persistent=true]",
			"fill 8 151 24 16 158 24 stone_bricks", "setblock 11 151 13 chest", "setblock 13 151 14 oak_fence", "setblock 6 151 11 torch",
			"summon cow 9 151 14 {NoAI:1b}", "summon armor_stand 11 151 16", "setblock 12 151 11 short_grass"},
		{"tampa", "60", "time set noon", "weather clear", "kill @e[type=!player]", "fill 5 151 10 12 152 10 air", "setblock 6 151 10 chest[facing=north]",
			"setblock 8 151 10 chest[facing=north,type=left]", "setblock 9 151 10 chest[facing=north,type=right]", "setblock 11 151 10 ender_chest[facing=north]",
			"setblock 12 151 10 trapped_chest[facing=west]", "tp @s 9 152 6 0 25", "#lid 8 151 10 1", "#crack 6 151 10"},
		{"tampa-fechada", "60", "#lid 8 151 10 0"},
		// "strict" deixa meia cama e placa sem apoio no lugar
		{"moveis", "100", "time set noon", "weather clear", "kill @e[type=!player]", "fill 0 151 7 18 153 14 air strict", "tp @s 9 153 5 0 30",
			"setblock 5 151 9 red_bed[facing=south,part=foot] strict", "setblock 5 151 10 red_bed[facing=south,part=head] strict",
			"setblock 6 151 12 blue_bed[facing=east,part=foot] strict", "setblock 7 151 12 blue_bed[facing=east,part=head] strict",
			"setblock 8 151 9 red_shulker_box[facing=up] strict", "setblock 9 151 9 shulker_box[facing=north] strict",
			"setblock 10 151 9 blue_shulker_box[facing=down] strict",
			"setblock 11 151 9 oak_sign[rotation=8]{front_text:{messages:[\"Stardust\",\"moveis\",\"\",\"\"]}} strict",
			"setblock 12 151 9 birch_sign[rotation=6] strict", "setblock 13 151 11 stone",
			"setblock 13 151 10 oak_wall_sign[facing=north]{front_text:{messages:[\"parede\",\"com texto\",\"\",\"\"]}} strict",
			"setblock 9 152 11 cherry_hanging_sign[rotation=6,attached=false] strict",
			"setblock 11 152 11 cherry_hanging_sign[rotation=6,attached=true] strict", "setblock 7 152 10 oak_wall_hanging_sign[facing=north] strict",
			"setblock 10 151 12 lime_shulker_box strict", "#lid 10 151 12 1", "#crack 5 151 9"},
		{"moveis-sem", "60", "#models off"},
		{"moveis-com", "60", "#models on"},
		// placas escritas, para comparar com e sem o texto pronto
		{"textos", "100", "time set noon", "weather clear", "kill @e[type=!player]", "fill 0 151 7 18 153 14 air strict", "tp @s 9 152 6 0 15", "setblock 6 151 10 oak_sign[rotation=8]{front_text:{messages:[\"Stardust\",\"Loja\",\"64 Diamante\",\"C 10 : V 5\"]}} strict", "setblock 7 151 10 birch_sign[rotation=8]{front_text:{messages:[{text:\"verde\",color:\"green\"},{text:\"negrito\",bold:1b},{text:\"italico\",italic:1b,color:\"blue\"},{text:\"risco\",underlined:1b,strikethrough:1b}]}} strict", "setblock 8 151 10 oak_sign[rotation=8]{front_text:{messages:[\"tinta\",\"vermelha\",\"\",\"\"],color:\"red\"}} strict", "setblock 9 151 10 spruce_sign[rotation=8]{front_text:{messages:[\"brilha\",\"lime\",\"\",\"\"],color:\"lime\",has_glowing_text:1b}} strict", "setblock 10 151 10 oak_sign[rotation=8]{front_text:{messages:[{text:\"segredo\",obfuscated:1b},\"normal\",\"\",\"\"]}} strict", "setblock 11 151 10 oak_sign[rotation=8]{front_text:{messages:[\"Ação é órfã\",\"漢字 ok\",\"\",\"\"]}} strict", "setblock 12 151 10 oak_sign[rotation=8]{front_text:{messages:[\"linha longa demais para a placa\",\"\",\"\",\"\"]}} strict", "setblock 6 152 12 oak_sign[rotation=0]{back_text:{messages:[\"no\",\"verso\",\"\",\"\"]}} strict", "setblock 7 152 12 oak_sign[rotation=6]{front_text:{messages:[\"girada\",\"rot 6\",\"\",\"\"]}} strict", "setblock 9 152 13 stone", "setblock 9 152 12 oak_wall_sign[facing=north]{front_text:{messages:[\"parede\",\"na pedra\",\"\",\"\"]}} strict", "setblock 10 152 12 birch_sign[rotation=8] strict", "setblock 11 152 12 cherry_hanging_sign[rotation=8]{front_text:{messages:[\"pendurada\",\"\",\"\",\"\"]}} strict"},
		{"textos-sem", "60", "#texts off"},
		{"textos-com", "60", "#texts on"},
		{"textos-troca", "60", "data merge block 6 151 10 {front_text:{messages:[\"Mudou\",\"\",\"\",\"\"]}}", "data merge block 8 151 10 {front_text:{messages:[\"\",\"\",\"\",\"\"]}}", "data merge block 10 152 12 {front_text:{messages:[\"ganhou\",\"texto\",\"\",\"\"]}}"},
		// copa vista de fora e de baixo, com e sem as faces entre folhas
		{"folhas-sem", "100", "kill @e[type=!player]", "fill 0 151 7 18 153 14 air strict", "tp @s 13 151 9 45 -15", "#leaves off"},
		{"folhas-com", "100", "#leaves on"},
		{"entidades", "100", "difficulty easy", "time set noon", "weather clear", "fill 0 151 7 18 153 14 air strict", "kill @e[type=!player]", "tp @s 9 153 4 0 25", "summon cow 5 151 9 {NoAI:1b,Silent:1b}", "summon sheep 7 151 9 {NoAI:1b,Silent:1b,Color:14b}", "summon pig 9 151 9 {NoAI:1b,Silent:1b}", "summon villager 11 151 9 {NoAI:1b,Silent:1b}", "summon zombie 13 151 9 {NoAI:1b,Silent:1b,equipment:{head:{id:\"iron_helmet\"},chest:{id:\"iron_chestplate\",components:{\"minecraft:enchantments\":{\"minecraft:protection\":1}}},legs:{id:\"iron_leggings\"},feet:{id:\"iron_boots\"}}}", "summon skeleton 5 151 11 {NoAI:1b,Silent:1b,equipment:{mainhand:{id:\"bow\"}}}", "summon armor_stand 7 151 11 {NoAI:1b,Silent:1b,equipment:{head:{id:\"leather_helmet\",components:{\"minecraft:dyed_color\":16711680}},chest:{id:\"leather_chestplate\",components:{\"minecraft:dyed_color\":255}},legs:{id:\"leather_leggings\",components:{\"minecraft:dyed_color\":65280}},feet:{id:\"leather_boots\",components:{\"minecraft:dyed_color\":16776960}}}}", "summon wolf 9 151 11 {NoAI:1b,Silent:1b}", "summon creeper 11 151 11 {NoAI:1b,Silent:1b}", "summon horse 13 151 11 {NoAI:1b,Silent:1b,equipment:{body:{id:\"iron_horse_armor\"}}}", "summon slime 5 151 13 {NoAI:1b,Silent:1b,Size:1}", "summon cow 7 151 13 {NoAI:1b,Silent:1b,Age:-24000}", "summon zombie 9 151 13 {NoAI:1b,Silent:1b,active_effects:[{id:\"invisibility\",duration:-1,show_particles:0b}],equipment:{head:{id:\"iron_helmet\"},chest:{id:\"iron_chestplate\",components:{\"minecraft:enchantments\":{\"minecraft:protection\":1}}},legs:{id:\"iron_leggings\"},feet:{id:\"iron_boots\"}}}", "summon cow 11 151 13 {NoAI:1b,Silent:1b,CustomName:\"Mimosa\",CustomNameVisible:1b}", "summon cow 13 151 13 {NoAI:1b,Silent:1b,Glowing:1b}", "tick freeze"},
		{"entidades-sem", "60", "#entities off"},
		{"entidades-com", "60", "#entities on"},
		// a tela pausa o servidor local: tudo que precisa dele vem antes, e os "#wait" deixam os chunks chegarem
		{"tela", "60", "tp @s 10.5 90 3.5 0 10", "gamerule send_command_feedback false", "fill -20 150 -20 36 158 36 air",
			"#wait", "#wait", "#wait", "#wait", "#wait", "#wait", "#wait", "#wait", "#wait", "#wait", "#wait", "#wait", "#wait", "#screen 0"},
		{"tela-low", "60", "#screen profile 0"},
		{"tela-aba", "60", "#screen 1"},
		{"tela-pref", "60", "#screen 2"},
		{"tela-fim", "60", "#screen profile 1", "#screen close"},
		// itens no chão, em molduras e item_display (que não giram), com o tick congelado
		{"itens", "100", "tick unfreeze", "time set noon", "weather clear", "kill @e[type=!player]", "#wait", "#wait", "#wait", "kill @e[type=!player]", "fill 0 150 0 18 150 20 smooth_stone", "fill 0 151 7 18 153 14 air strict", "tp @s 9 152 6 0 30",
			"summon item 7 151 9 {Item:{id:\"grass_block\",count:1},Age:-32768s,PickupDelay:32767s,NoGravity:1b}",
			"summon item 8 151 9 {Item:{id:\"diamond_pickaxe\",count:1},Age:-32768s,PickupDelay:32767s,NoGravity:1b}",
			"summon item 9 151 9 {Item:{id:\"blue_stained_glass\",count:1},Age:-32768s,PickupDelay:32767s,NoGravity:1b}",
			"summon item 10 151 9 {Item:{id:\"leather_chestplate\",count:1,components:{\"minecraft:dyed_color\":65280}},Age:-32768s,PickupDelay:32767s,NoGravity:1b}",
			"summon item 11 151 9 {Item:{id:\"golden_apple\",count:1,components:{\"minecraft:enchantment_glint_override\":true}},Age:-32768s,PickupDelay:32767s,NoGravity:1b}",
			"summon item_display 7.5 152 11 {item:{id:\"slime_block\",count:1}}",
			"summon item_display 11.5 152 11 {item:{id:\"iron_axe\",count:1},item_display:\"fixed\"}",
			"setblock 9 152 12 stone", "summon item_frame 9 152 11 {Facing:2b,Item:{id:\"diamond_sword\",count:1,components:{\"minecraft:enchantment_glint_override\":true}}}", "#wait", "#wait", "tick freeze"},
		{"itens-sem", "60", "#items off"},
		{"itens-com", "60", "#items on"},
		// o congelamento logo depois segura as partículas vivas
		{"particulas", "200", "tick unfreeze", "kill @e[type=!player]", "#wait", "particle flame 7 152 10 0.6 0.6 0.4 0 60 force", "particle entity_effect{color:[0.2,0.5,0.9,0.6]} 9 152 10 0.6 0.6 0.4 0 60 force", "particle crit 11 152 10 0.6 0.6 0.4 0 60 force", "particle large_smoke 9 153 11 0.8 0.4 0.4 0 30 force", "tick freeze"},
		{"particulas-sem", "60", "#particles off"},
		{"particulas-com", "60", "#particles on"},
		// nomes de entidades e text_display, com o tick congelado
		{"nomes", "100", "tick unfreeze", "time set noon", "weather clear", "kill @e[type=!player]", "#wait", "#wait", "#wait", "kill @e[type=!player]", "fill 0 150 0 18 150 20 smooth_stone", "fill 0 151 7 18 156 14 air strict", "tp @s 9 152 6 0 5",
			"summon armor_stand 12 154 13 {Invisible:1b,Marker:1b,NoGravity:1b,CustomNameVisible:1b,CustomName:\"Steve\"}",
			"summon armor_stand 9 154 13 {Invisible:1b,Marker:1b,NoGravity:1b,CustomNameVisible:1b,CustomName:{text:\"Colorido\",color:\"gold\"}}",
			"summon armor_stand 6 154 13 {Invisible:1b,Marker:1b,NoGravity:1b,CustomNameVisible:1b,CustomName:{text:\"Estilos\",bold:1b,italic:1b,strikethrough:1b,underlined:1b}}",
			"summon armor_stand 12 153 13 {Invisible:1b,Marker:1b,NoGravity:1b,CustomNameVisible:1b,CustomName:\"Ação, coração: àéîõü\"}",
			"summon armor_stand 9 153 13 {Invisible:1b,Marker:1b,NoGravity:1b,CustomNameVisible:1b,CustomName:\"日本語 中文 한글\"}",
			"summon armor_stand 6 153 13 {Invisible:1b,Marker:1b,NoGravity:1b,CustomNameVisible:1b,CustomName:\"שלום مرحبا 123\"}",
			"summon armor_stand 12 152 13 {Invisible:1b,Marker:1b,NoGravity:1b,CustomNameVisible:1b,CustomName:{text:\"ofuscado\",obfuscated:1b}}",
			"setblock 9 152 12 stone",
			"summon armor_stand 9 152 14 {Invisible:1b,Marker:1b,NoGravity:1b,CustomNameVisible:1b,CustomName:\"Atrás do bloco\"}",
			"setblock 6 152 12 stone",
			"summon text_display 6 152 13 {billboard:\"center\",text:\"Vendo através\\nsegunda linha\",see_through:1b}",
			"summon text_display 12 151 11 {billboard:\"center\",text:{text:\"Com sombra\\ne duas linhas\",color:\"aqua\"},shadow:1b}",
			"summon text_display 10 151 11 {billboard:\"center\",text:\"À esquerda\\nx\\nlinha bem comprida\",alignment:\"left\"}",
			"summon text_display 8 151 11 {billboard:\"center\",text:\"Fundo colorido\\nvermelho\",background:-1062591966}",
			"summon text_display 6 151 11 {billboard:\"center\",text:\"Texto\\ntranslúcido\",text_opacity:110b}",
			"#wait", "#wait", "tick freeze"},
		{"nomes-sem", "60", "#names off"},
		{"nomes-com", "60", "#names on"},
		// texturas animadas à vista, de costas para elas e de volta: nada pode ficar velho
		{"animacoes", "150", "tick unfreeze", "time set noon", "weather clear", "kill @e[type=!player]", "#wait", "#wait", "#wait", "kill @e[type=!player]",
			"fill 0 149 0 18 149 20 smooth_stone", "fill 0 150 0 18 150 20 smooth_stone", "fill 0 151 7 18 156 16 air strict", "tp @s 9 153 5 0 35",
			"fill 6 150 9 7 150 11 water", "fill 8 151 8 8 151 13 stone", "fill 10 151 8 10 151 13 stone", "setblock 9 151 8 stone", "setblock 9 151 13 water",
			"fill 11 150 9 12 150 11 lava", "setblock 13 150 10 netherrack", "setblock 13 151 10 fire",
			"fill 3 151 14 6 155 14 obsidian", "fill 4 152 14 5 154 14 nether_portal[axis=x] strict",
			"setblock 7 151 14 prismarine", "setblock 8 151 14 sea_lantern", "setblock 9 151 14 sculk_sensor", "setblock 10 151 14 sculk",
			"setblock 11 151 14 magma_block", "setblock 12 151 14 furnace[facing=north,lit=true]", "setblock 13 151 14 blast_furnace[facing=north,lit=true]",
			"summon item 5 151 10 {Item:{id:\"magma_block\",count:1},Age:-32768s,PickupDelay:32767s,NoGravity:1b}",
			"summon item_display 14.5 152 12 {item:{id:\"prismarine\",count:1}}", "give @s minecraft:sea_lantern", "#wait", "#wait"},
		{"animacoes-costas", "100", "tp @s 9 153 5 180 35"},
		{"animacoes-volta", "0", "tp @s 9 153 5 0 35"},
		// congelado: com e sem a pausa tem de sair a mesma imagem
		{"animacoes-com", "250", "tick freeze"},
		{"animacoes-sem", "10", "#animations off"},
		{"animacoes-fim", "10", "#animations on", "tick unfreeze"},
	};
	private static void scenes(Minecraft mc) {
		// "1" = todas; outro número = só as primeiras; nomes separados por vírgula = só essas (o palco vem junto)
		String wanted = System.getProperty("stardust.bench.cenas");
		int limit = wanted.matches("\\d+") ? Integer.parseInt(wanted) : 1;
		while (!wanted.matches("\\d+") && scene < SCENE_LIST.length && !java.util.List.of(wanted.split(",")).contains(SCENE_LIST[scene][0])) scene++;
		if (scene >= (limit <= 1 ? SCENE_LIST.length : Math.min(limit, SCENE_LIST.length))) {
			if (++sceneTicks == 20) mc.stop();
			return;
		}
		String[] current = SCENE_LIST[scene];
		int wait = Integer.parseInt(current[1]);
		mc.player.getAbilities().flying = true;
		// um comando a cada 10 ticks: os relativos precisam do teleporte anterior já aplicado
		int i = sceneTicks / 10 + 2;
		if (sceneTicks % 10 == 0 && i < current.length) run(mc, current[i]);
		int ready = wait + current.length * 10;
		if (++sceneTicks < ready || mc.getOverlay() != null) return;
		String name = current[0] + "-" + com.mojang.blaze3d.systems.RenderSystem.getDevice().getBackendName();
		shot(mc, name + ".png");
		StardustBoost.LOGGER.info("BENCH cena {}", current[0]);
		scene++;
		sceneTicks = 0;
	}

	private static void run(Minecraft mc, String step) {
		String[] words = step.split(" ");
		switch (words[0]) {
			case "#models" -> {
				StardustBoost.models = words[1].equals("on");
				StaticModels.refresh();
			}
			case "#texts" -> {
				StardustBoost.texts = words[1].equals("on");
				StaticModels.refresh();
			}
			case "#leaves" -> {
				StardustBoost.leaves = words[1].equals("on");
				StaticModels.refresh();
			}
			case "#entities" -> {
				StardustBoost.vertices = words[1].equals("on");
				StardustBoost.uploads = words[1].equals("on");
			}
			case "#particles" -> StardustBoost.particles = words[1].equals("on");
			case "#items" -> StardustBoost.items = words[1].equals("on");
			case "#names" -> StardustBoost.names = words[1].equals("on");
			case "#animations" -> StardustBoost.animations = words[1].equals("on");
			// rachadura como a de outro jogador, que não precisa segurar o botão
			case "#crack" -> mc.level.destroyBlockProgress(-1,
				new BlockPos(Integer.parseInt(words[1]), Integer.parseInt(words[2]), Integer.parseInt(words[3])), 6);
			case "#lid" -> mc.level.getBlockEntity(new BlockPos(Integer.parseInt(words[1]), Integer.parseInt(words[2]), Integer.parseInt(words[3])))
				.triggerEvent(1, Integer.parseInt(words[4]));
			case "#wait" -> {}
			case "#screen" -> {
				if (words[1].equals("close")) {
					mc.setScreen(null);
				} else if (words[1].equals("profile")) {
					if (mc.screen instanceof GraphicsScreen screen) screen.applyProfile(Integer.parseInt(words[2]));
				} else {
					// pede a tela do jogo, para testar a troca pela nossa
					if (!(mc.screen instanceof GraphicsScreen)) mc.setScreen(new VideoSettingsScreen(null, mc, mc.options));
					((GraphicsScreen) mc.screen).showTab(Integer.parseInt(words[1]));
				}
			}
			default -> command(mc, step);
		}
	}

	/** Completa a cada tick o que morreu, para a carga ficar estável. */
	private static void spawnParticles(Minecraft mc) {
		ParticleOptions[] types = {ParticleTypes.FLAME, ParticleTypes.SMOKE, ColorParticleOption.create(ParticleTypes.ENTITY_EFFECT, 0xFF3070E0), ParticleTypes.CRIT};
		for (int i = Integer.parseInt(mc.particleEngine.countParticles()); i < 6000; i++) {
			double a = RANDOM.nextDouble() * Math.PI * 2, d = 3 + RANDOM.nextDouble() * 11;
			// direto no motor: a opção de partículas do jogo mudaria a carga
			mc.particleEngine.createParticle(types[i % types.length], mc.player.getX() + Math.cos(a) * d,
				mc.player.getY() + RANDOM.nextDouble() * 4, mc.player.getZ() + Math.sin(a) * d, 0, 0, 0);
		}
	}

	/** Uns 600 itens parados, blocos e ferramentas ou comidas alternados, alguns encantados, a mais de 2 blocos do jogador. */
	private static void dropItems(Minecraft mc) {
		String[] blocks = {"stone", "grass_block", "oak_log", "crafting_table", "furnace", "glass", "bricks", "tnt", "bookshelf", "pumpkin"};
		String[] flats = {"diamond_sword", "iron_pickaxe", "golden_axe", "bow", "bread", "apple", "cooked_beef", "carrot", "diamond"};
		command(mc, "gamerule send_command_feedback false");
		for (int row = 0; row < 25; row++) {
			for (int col = 0; col < 25; col++) {
				double x = col - 3.5, z = row + 2.5;
				if (Math.hypot(x - 8.5, z - 8.5) <= 2) continue;
				int i = row * 25 + col;
				String[] kind = i % 2 == 0 ? blocks : flats;
				String glint = i % 10 == 1 ? ",components:{\"minecraft:enchantment_glint_override\":true}" : "";
				command(mc, String.format(Locale.ROOT, "summon item %.1f 151 %.1f {Item:{id:\"%s\",count:1%s},Age:-32768s,PickupDelay:32767s,NoGravity:1b}",
					x, z, kind[i / 2 % kind.length], glint));
			}
		}
	}

	/** 200 armor stands com nome e 150 text_display, à frente e dos lados, entre 4 e 30 blocos do jogador. */
	private static void spawnNames(Minecraft mc) {
		String[] colors = {"white", "gold", "aqua", "green", "red", "light_purple"};
		command(mc, "gamerule send_command_feedback false");
		for (int i = 0; i < 200; i++) {
			command(mc, String.format(Locale.ROOT, "summon armor_stand %d %.1f %d {Invisible:1b,Marker:1b,NoGravity:1b,CustomNameVisible:1b,CustomName:{text:\"Jogador %d\",color:\"%s\"}}",
				i % 20 * 2 - 10, 151 + i % 3 * 0.7, 13 + i / 20 * 2, i, colors[i % colors.length]));
		}
		for (int i = 0; i < 150; i++) {
			command(mc, String.format(Locale.ROOT, "summon text_display %.1f %.1f %d {billboard:\"center\",shadow:%db,text:{text:\"Texto flutuante %d\\nsegunda linha\",color:\"%s\"}}",
				i % 15 * 2.5 - 9, 153.5 + i % 3 * 0.8, 14 + i / 15 * 2, i % 2, i, colors[i % 4]));
		}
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
		String biome = System.getProperty("stardust.bench.bioma");
		if (biome != null) { // em cima das árvores do bioma mais próximo
			var server = mc.getSingleplayerServer();
			server.execute(() -> {
				var level = server.overworld();
				var found = level.findClosestBiome3d(b -> b.is(Identifier.withDefaultNamespace(biome)), level.getRespawnData().pos(), 6400, 32, 64);
				if (found == null) throw new IllegalStateException("Bioma não encontrado: " + biome);
				int x = found.getFirst().getX(), z = found.getFirst().getZ();
				level.getChunk(x >> 4, z >> 4);
				server.getPlayerList().getPlayers().getFirst().teleportTo(x + 0.5, level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) + 1, z + 0.5);
			});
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
		boolean items = System.getProperty("stardust.bench.itens") != null;
		boolean names = System.getProperty("stardust.bench.nomes") != null;
		if (items || PARTICLES || names) { // plataforma no alto, como a dos baús
			mc.player.connection.sendCommand("execute in minecraft:overworld run tp @s 8.5 151 8.5 0 10");
			mc.player.connection.sendCommand("fill -17 150 -17 33 150 33 smooth_stone");
		}
		if (items) dropItems(mc);
		if (names) spawnNames(mc);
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
