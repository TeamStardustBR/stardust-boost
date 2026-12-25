package br.com.teamstardust.boost;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import java.util.Locale;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class StardustBoost implements ClientModInitializer {
	public static final Logger LOGGER = LoggerFactory.getLogger("stardust-boost");

	/** Desligado pelo benchmark para medir o jogo sem as otimizações. */
	public static boolean enabled = true;
	/** Desliga só o terreno próprio. */
	public static boolean terrain = true;
	/** Desliga só o corte de faces de costas. */
	public static boolean faces = true;
	/** Desliga só o corte de entidades escondidas. */
	public static boolean entities = true;
	/** Desliga só o corte de seções fora da tela. */
	public static boolean view = true;
	/** Desliga só o corte de terreno atrás dos morros. */
	public static boolean hills = true;
	/** Desliga só o carregamento de mais chunks ao mesmo tempo no mundo local. */
	public static volatile boolean chunks = true;
	public static final int CHUNKS_AT_ONCE = Integer.getInteger("stardust.chunks", 64);
	/** O que o benchmark desliga na referência: tudo, só o terreno (etapa1), só o corte de faces (terreno) só o de entidades (entidades) ou só o de seções fora da tela (visao) ou só o de terreno atrás dos morros (morros). */
	private static final String BASE = System.getProperty("stardust.base", "");

	/** {@code false} = trecho de referência do benchmark. */
	static void measure(boolean on) {
		switch (BASE) {
			case "etapa1" -> terrain = on;
			case "terreno" -> faces = on;
			case "entidades" -> entities = on;
			case "visao" -> view = on;
			case "morros" -> hills = on;
			default -> enabled = on;
		}
	}

	@Override
	public void onInitializeClient() {
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) -> dispatcher.register(
			literal("boostbench")
				.executes(c -> bench(c.getSource(), 3))
				.then(argument("segundos", IntegerArgumentType.integer(1, 60))
					.executes(c -> bench(c.getSource(), IntegerArgumentType.getInteger(c, "segundos"))))
		));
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
