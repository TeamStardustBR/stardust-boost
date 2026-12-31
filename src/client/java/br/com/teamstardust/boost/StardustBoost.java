package br.com.teamstardust.boost;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import java.util.Locale;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class StardustBoost implements ClientModInitializer {
	public static final Logger LOGGER = LoggerFactory.getLogger("stardust-boost");

	/** Desligado pelo benchmark para medir o jogo sem as otimizações. */
	public static volatile boolean enabled = true;
	/** Desliga só o terreno próprio. */
	public static boolean terrain = true;
	/** Desliga só o corte de faces de costas. */
	public static boolean faces = true;
	/** Desliga só o corte de entidades escondidas. */
	public static boolean entities = true;
	/** Desliga só os baús, camas, shulkers e placas na malha do terreno. */
	public static volatile boolean models = true;
	/** Desliga só o texto pronto das placas. */
	public static volatile boolean texts = true;
	/** Desliga só a escrita própria dos vértices das entidades. */
	public static volatile boolean vertices = true;
	/** Desliga só a escrita própria dos vértices dos itens. */
	public static volatile boolean items = true;
	/** Desliga só a escrita própria das partículas e a luz guardada nelas. */
	public static volatile boolean particles = true;
	/** Desliga só os vértices prontos dos nomes e textos flutuantes. */
	public static volatile boolean names = true;
	/** Desliga só a pausa das texturas animadas fora de uso. */
	public static volatile boolean animations = true;
	/** Ticks do cliente, que seguem andando na pausa e com o tick congelado; começa em 1 porque 0 é "nunca lido". */
	public static int ticks = 1;
	/** Desliga só o envio por buffers mapeados. */
	public static volatile boolean uploads = true;
	/** Desliga só o limite de quadros na fila da placa. */
	public static boolean queue = true;
	/** Desliga só o corte das faces entre folhas. */
	public static volatile boolean leaves = true;
	/** Desliga só o corte de seções fora da tela. */
	public static boolean view = true;
	/** Desliga só o corte de terreno atrás dos morros. */
	public static boolean hills = true;
	/** Desliga só o carregamento de mais chunks ao mesmo tempo no mundo local. */
	public static volatile boolean chunks = true;
	public static final int CHUNKS_AT_ONCE = Integer.getInteger("stardust.chunks", 64);
	/** O que o benchmark desliga na referência: tudo, só o terreno (etapa1), só o corte de faces (terreno) só o de entidades (entidades) ou só o de seções fora da tela (visao), só os modelos no terreno (modelos) ou só o de terreno atrás dos morros (morros) ou só o texto pronto das placas (textos) ou só a escrita dos vértices das entidades (vertices) ou só o envio por buffers mapeados (envio) ou só o corte das faces entre folhas (folhas) ou só o limite da fila da placa (fila) ou só os vértices dos itens (itens) ou só as partículas (particulas) ou só os vértices prontos dos nomes e textos flutuantes (nomes) ou só a pausa das texturas animadas fora de uso (animacoes). */
	private static final String BASE = System.getProperty("stardust.base", "");

	/** {@code false} = trecho de referência do benchmark. @return se há seções a remontar antes de medir */
	static boolean measure(boolean on) {
		boolean before = enabled && models, beforeTexts = before && texts, beforeLeaves = enabled && leaves;
		switch (BASE) {
			case "etapa1" -> terrain = on;
			case "terreno" -> faces = on;
			case "entidades" -> entities = on;
			case "visao" -> view = on;
			case "modelos" -> models = on;
			case "morros" -> hills = on;
			case "textos" -> texts = on;
			case "vertices" -> vertices = on;
			case "envio" -> uploads = on;
			case "folhas" -> leaves = on;
			case "fila" -> queue = on;
			case "itens" -> items = on;
			case "particulas" -> particles = on;
			case "nomes" -> names = on;
			case "animacoes" -> animations = on;
			default -> enabled = on;
		}
		return ((enabled && models) != before || (enabled && models && texts) != beforeTexts || (enabled && leaves) != beforeLeaves) && StaticModels.refresh();
	}

	@Override
	public void onInitializeClient() {
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) -> dispatcher.register(
			literal("boostbench")
				.executes(c -> bench(c.getSource(), 3))
				.then(argument("segundos", IntegerArgumentType.integer(1, 60))
					.executes(c -> bench(c.getSource(), IntegerArgumentType.getInteger(c, "segundos"))))
		));
		ClientTickEvents.END_CLIENT_TICK.register(mc -> ticks++);
		ClientTickEvents.END_CLIENT_TICK.register(StaticModels::tick);
		// fora do mundo não há quadro que feche os buffers das placas
		ClientTickEvents.END_CLIENT_TICK.register(mc -> SignTexts.drain());
		if (System.getProperty("stardust.bench") != null) AutoBench.register();
	}

	private static int bench(FabricClientCommandSource source, int seconds) {
		boolean started = Benchmark.start(source.getClient(), seconds, r -> {
			source.sendFeedback(Component.literal("Sem Stardust Boost: " + r.off()));
			source.sendFeedback(Component.literal("Com Stardust Boost: " + r.on()));
			source.sendFeedback(Component.literal(String.format(Locale.ROOT, "Ganho: %+.1f%%", r.gainPercent())));
		});
		if (!started) {
			source.sendError(Component.literal("Já existe um benchmark em andamento."));
			return 0;
		}
		source.sendFeedback(Component.literal("Medindo por " + seconds * Benchmark.SEGMENTS + " s. Não abra menus."));
		return 1;
	}
}
