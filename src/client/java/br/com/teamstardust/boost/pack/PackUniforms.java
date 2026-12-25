package br.com.teamstardust.boost.pack;

import br.com.teamstardust.boost.StardustBoost;
import br.com.teamstardust.boost.shaders.Expression;
import br.com.teamstardust.boost.shaders.ShaderTranslator.Field;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.SkyRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.material.FogType;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** Valores do quadro para os uniforms do formato e para as expressões do shaders.properties. */
final class PackUniforms {
	private record Custom(String name, Expression.Node node) {}

	private final Map<String, float[]> values = new HashMap<>();
	private final Map<String, Expression.Node> defaults = new HashMap<>();
	private final List<Custom> custom = new ArrayList<>();
	private final Set<String> missing = new HashSet<>();
	private final float sunPathRotation, shadowDistance;
	/** Fixa o contador para capturas comparáveis: o ruído e o TAA dependem dele. */
	private static final Integer FIXED_FRAME = Integer.getInteger("stardust.shaderframe");
	private long lastNanos;
	private int frame;
	private float time, wetness;
	private float eyeBlock = -1, eyeSky;

	PackUniforms(Map<String, String> properties, float sunPathRotation, float shadowDistance) {
		this.sunPathRotation = sunPathRotation;
		this.shadowDistance = shadowDistance;
		properties.forEach((key, value) -> {
			String[] parts = key.split("\\.");
			if (parts.length != 3 || !parts[0].equals("uniform") && !parts[0].equals("variable")) return;
			try {
				custom.add(new Custom(parts[2], Expression.parse(value)));
			} catch (IllegalArgumentException e) {
				StardustBoost.LOGGER.warn("Shader pack: {} ignorado: {}", key, e.getMessage());
			}
		});
	}

	private void put(String name, float... value) {
		values.put(name, value);
	}

	private void put(String name, Matrix4fc matrix) {
		values.put(name, matrix.get(new float[16]));
	}

	private void matrix(String name, Matrix4f matrix) {
		float[] previous = values.get(name);
		put(name.replace("gbuffer", "gbufferPrevious"), previous == null ? matrix.get(new float[16]) : previous);
		put(name, matrix);
		put(name + "Inverse", matrix.invert(new Matrix4f()));
	}

	void update(Minecraft mc, CameraRenderState camera, SkyRenderState sky, Matrix4fc projection, float partialTick, int width, int height) {
		var level = mc.level;
		var player = mc.player;
		long now = System.nanoTime();
		float delta = lastNanos == 0 ? 0 : Math.min((now - lastNanos) / 1e9f, 1);
		lastNanos = now;
		frame = (frame + 1) % 720720;
		time = (time + delta) % 3600;
		put("frameCounter", FIXED_FRAME != null ? FIXED_FRAME : frame);
		put("frameTime", FIXED_FRAME != null ? 1 / 60f : delta);
		put("frameTimeCounter", FIXED_FRAME != null ? 100 : time);
		put("viewWidth", width);
		put("viewHeight", height);
		put("aspectRatio", width / (float) height);
		put("near", 0.05f);
		put("far", mc.options.getEffectiveRenderDistance() * 16);

		float[] previous = values.getOrDefault("cameraPosition", new float[] {(float) camera.pos.x, (float) camera.pos.y, (float) camera.pos.z});
		put("previousCameraPosition", previous);
		put("cameraPosition", (float) camera.pos.x, (float) camera.pos.y, (float) camera.pos.z);
		put("eyeAltitude", (float) camera.pos.y);
		Matrix4f modelView = new Matrix4f(camera.viewRotationMatrix);
		matrix("gbufferModelView", modelView);
		matrix("gbufferProjection", new Matrix4f(projection));

		// como o jogo desenha o sol: giro de -90° em y e depois o ângulo do dia em x
		float sunRadians = sky.sunAngle, moonRadians = sky.moonAngle;
		Vector3f sun = celestial(sunRadians), moon = celestial(moonRadians);
		float sunAngle = Mth.positiveModulo(sunRadians / Mth.TWO_PI + 0.25f, 1);
		boolean day = sunAngle < 0.5f;
		put("sunAngle", sunAngle);
		put("shadowAngle", day ? sunAngle : sunAngle - 0.5f);
		put("sunPosition", view(modelView, sun));
		put("moonPosition", view(modelView, moon));
		put("shadowLightPosition", view(modelView, day ? sun : moon));
		put("upPosition", view(modelView, new Vector3f(0, 1, 0)));
		Matrix4f shadowView = new Matrix4f().lookAt(new Vector3f(day ? sun : moon).mul(100), new Vector3f(), new Vector3f(0, 0, 1));
		Matrix4f shadowProjection = new Matrix4f().ortho(-shadowDistance, shadowDistance, -shadowDistance, shadowDistance, 0.05f, 256);
		put("shadowModelView", shadowView);
		put("shadowModelViewInverse", shadowView.invert(new Matrix4f()));
		put("shadowProjection", shadowProjection);
		put("shadowProjectionInverse", shadowProjection.invert(new Matrix4f()));

		long clock = level.getOverworldClockTime();
		put("worldTime", clock % 24000);
		put("worldDay", clock / 24000);
		put("moonPhase", sky.moonPhase.index());
		float rain = level.getRainLevel(partialTick);
		wetness += (rain - wetness) * (1 - (float) Math.pow(0.5, delta / (rain > wetness ? 30 : 10)));
		put("rainStrength", rain);
		put("wetness", wetness);
		put("endFlashIntensity", sky.endFlashIntensity);

		FogType fog = camera.fogType;
		put("isEyeInWater", fog == FogType.WATER ? 1 : fog == FogType.LAVA ? 2 : fog == FogType.POWDER_SNOW ? 3 : 0);
		put("blindness", player.hasEffect(MobEffects.BLINDNESS) ? 1 : 0);
		put("darknessFactor", player.hasEffect(MobEffects.DARKNESS) ? 1 : 0);
		put("darknessLightFactor", 0);
		put("nightVision", player.hasEffect(MobEffects.NIGHT_VISION) ? 1 : 0);
		BlockPos eye = BlockPos.containing(player.getEyePosition(partialTick));
		float block = level.getBrightness(LightLayer.BLOCK, eye) * 16, skyLight = level.getBrightness(LightLayer.SKY, eye) * 16;
		float blend = eyeBlock < 0 || FIXED_FRAME != null ? 1 : 1 - (float) Math.pow(0.5, delta / 0.5);
		eyeBlock = eyeBlock < 0 ? block : eyeBlock + (block - eyeBlock) * blend;
		eyeSky += (skyLight - eyeSky) * blend;
		put("eyeBrightness", block, skyLight);
		put("eyeBrightnessSmooth", Math.round(eyeBlock), Math.round(eyeSky));

		Vector4f color = camera.fogData.color;
		put("fogColor", color.x, color.y, color.z);
		put("skyColor", (sky.skyColor >> 16 & 255) / 255f, (sky.skyColor >> 8 & 255) / 255f, (sky.skyColor & 255) / 255f);
		float start = camera.fogData.renderDistanceStart, end = camera.fogData.renderDistanceEnd;
		put("stardust_FogColor", color.x, color.y, color.z, 1);
		put("stardust_FogStart", start);
		put("stardust_FogEnd", end);
		put("stardust_FogDensity", 0);
		put("fogStart", start);
		put("fogEnd", end);
		put("mc_chunkFade", 1);
		// a mão e a luz dela ficam para quando o item.properties for lido
		put("entityId", 0);
		put("entityColor", 0, 0, 0, 0);
		put("heldItemId", -1);
		put("heldItemId2", -1);
		put("heldBlockLightValue", 0);
		put("heldBlockLightValue2", 0);
		put("centerDepthSmooth", 1);
		put("screenBrightness", mc.options.gamma().get().floatValue());

		for (Custom c : custom) {
			try {
				values.put(c.name, c.node.eval(values::get));
			} catch (RuntimeException e) {
				if (missing.add(c.name)) StardustBoost.LOGGER.warn("Shader pack: uniform personalizado {}: {}", c.name, e.getMessage());
			}
		}
	}

	private Vector3f celestial(float angle) {
		Vector3f v = new Vector3f(0, 1, 0).rotateX(angle);
		if (sunPathRotation != 0) v.rotateZ(sunPathRotation * Mth.DEG_TO_RAD);
		return v.rotateY(-Mth.HALF_PI);
	}

	private static float[] view(Matrix4f modelView, Vector3f direction) {
		Vector3f v = modelView.transformDirection(direction, new Vector3f()).mul(100);
		return new float[] {v.x, v.y, v.z};
	}

	private float[] value(Field field, Map<String, String> initial) {
		float[] value = values.get(field.name());
		if (value != null) return value;
		String text = initial.get(field.name());
		if (text == null) {
			if (lastNanos != 0 && missing.add(field.name())) StardustBoost.LOGGER.info("Shader pack: uniform sem fonte, fica zero: {}", field.name());
			return null;
		}
		return defaults.computeIfAbsent(text, Expression::parse).eval(values::get);
	}

	/**
	 * Preenche o bloco std140 de um programa.
	 *
	 * @param renderStage fixo por desenho
	 */
	void write(ByteBuffer out, List<Field> fields, Map<String, String> initial, int renderStage) {
		for (Field field : fields) {
			if (field.count() > 0) continue; // shortcut: uniforms em array ficam zerados; nenhum do MakeUp é
			String type = field.type();
			float[] value = field.name().equals("renderStage") ? new float[] {renderStage} : value(field, initial);
			if (value == null) continue;
			int at = field.offset();
			if (type.startsWith("mat")) {
				int columns = type.charAt(3) - '0', rows = value.length == 16 ? 4 : columns;
				for (int c = 0; c < columns; c++) {
					for (int r = 0; r < columns && c * rows + r < value.length; r++) out.putFloat(at + c * 16 + r * 4, value[c * rows + r]);
				}
				continue;
			}
			int count = Character.isDigit(type.charAt(type.length() - 1)) ? type.charAt(type.length() - 1) - '0' : 1;
			boolean integer = type.startsWith("i") || type.startsWith("u") || type.startsWith("b");
			for (int i = 0; i < count; i++) {
				float x = value[value.length == 1 ? 0 : Math.min(i, value.length - 1)];
				if (integer) out.putInt(at + i * 4, (int) x);
				else out.putFloat(at + i * 4, x);
			}
		}
	}
}
