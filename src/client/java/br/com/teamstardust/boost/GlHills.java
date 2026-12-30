package br.com.teamstardust.boost;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.opengl.GlBuffer;
import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL43C;

/** Devolve todo estado que troca: os caches do jogo continuam valendo. */
public final class GlHills implements Hills.Backend {
	/** O último programa que passou pelo GlStateManager; o jogo e o mod só trocam por ele. */
	public static int currentProgram;
	private final int cull, box;
	private int vao;

	private GlHills(int cull, int box) {
		this.cull = cull;
		this.box = box;
	}

	/** @return null sem compute e SSBO (OpenGL 4.3) nos shaders de vértice e fragmento, ou se não compilar */
	static GlHills create() {
		// o jogo pede um contexto 3.3 e alguns drivers (NVIDIA) respeitam a versão: valem as extensões
		var caps = GL.getCapabilities();
		if (!caps.GL_ARB_compute_shader || !caps.GL_ARB_shader_storage_buffer_object || !caps.GL_ARB_shader_image_load_store
				|| GL11C.glGetInteger(GL43C.GL_MAX_VERTEX_SHADER_STORAGE_BLOCKS) < 1
				|| GL11C.glGetInteger(GL43C.GL_MAX_FRAGMENT_SHADER_STORAGE_BLOCKS) < 1) {
			return null;
		}
		int cull = program(new int[] {GL43C.GL_COMPUTE_SHADER}, new String[] {"cull.comp"});
		int box = program(new int[] {GL20C.GL_VERTEX_SHADER, GL20C.GL_FRAGMENT_SHADER}, new String[] {"box.vsh", "box.fsh"});
		return cull == 0 || box == 0 ? null : new GlHills(cull, box);
	}

	private static int program(int[] types, String[] names) {
		int program = GL20C.glCreateProgram();
		for (int i = 0; i < types.length; i++) {
			int shader = GL20C.glCreateShader(types[i]);
			GL20C.glShaderSource(shader, Hills.source(names[i]));
			GL20C.glCompileShader(shader);
			if (GL20C.glGetShaderi(shader, GL20C.GL_COMPILE_STATUS) == 0) {
				StardustBoost.LOGGER.warn("Shader {} inválido: {}", names[i], GL20C.glGetShaderInfoLog(shader));
			}
			GL20C.glAttachShader(program, shader);
			GL20C.glDeleteShader(shader);
		}
		GL20C.glLinkProgram(program);
		if (GL20C.glGetProgrami(program, GL20C.GL_LINK_STATUS) != 0) return program;
		StardustBoost.LOGGER.warn("Programa {} inválido: {}", names[0], GL20C.glGetProgramInfoLog(program));
		GL20C.glDeleteProgram(program);
		return 0;
	}

	@Override
	public void cull(int phase) {
		int previous = currentProgram;
		GlStateManager._glUseProgram(cull);
		storage(0, Hills.boxes());
		storage(1, Hills.visible());
		storage(2, TerrainRenderer.commandBuffer());
		storage(3, Hills.stats());
		params(phase);
		// escritas do fragment shader das caixas
		if (phase == 2) GL42C.glMemoryBarrier(GL43C.GL_SHADER_STORAGE_BARRIER_BIT);
		GL43C.glDispatchCompute((Hills.commands() + 63) / 64, 1, 1);
		GL42C.glMemoryBarrier(GL42C.GL_COMMAND_BARRIER_BIT | GL42C.GL_BUFFER_UPDATE_BARRIER_BIT | GL43C.GL_SHADER_STORAGE_BARRIER_BIT);
		unbind(4);
		GlStateManager._glUseProgram(previous);
	}

	/** Chamado dentro do passe, com o estado do pipeline de recorte aplicado pelo encoder. */
	void boxes() {
		int previous = currentProgram;
		if (vao == 0) vao = GlStateManager._glGenVertexArrays();
		GlStateManager._glBindVertexArray(vao); // sem atributos
		GlStateManager._glUseProgram(box);
		GlStateManager._colorMask(0);
		GlStateManager._depthMask(false);
		GlStateManager._disableCull();
		storage(0, Hills.boxes());
		storage(1, Hills.visible());
		uniform(33, RenderSystem.getProjectionMatrixBuffer());
		uniform(34, RenderSystem.getGlobalSettingsUniform().slice());
		uniform(35, Hills.sectionUniform());
		params(0);
		org.lwjgl.opengl.GL31C.glDrawArraysInstanced(GL11C.GL_TRIANGLES, 0, 36, Hills.sections());
		unbind(2);
		for (int i = 33; i <= 35; i++) GL30C.glBindBufferBase(GL31C.GL_UNIFORM_BUFFER, i, 0);
		GlStateManager._enableCull();
		GlStateManager._depthMask(true);
		GlStateManager._colorMask(15);
		GlStateManager._glUseProgram(previous);
	}

	private static void params(int phase) {
		GL30C.glUniform4ui(0, Hills.frame(), Hills.opaqueCommands(), Hills.commands(), phase);
	}

	private static void storage(int index, GpuBuffer buffer) {
		GL30C.glBindBufferBase(GL43C.GL_SHADER_STORAGE_BUFFER, index, ((GlBuffer) buffer).handle);
	}

	private static void unbind(int count) {
		for (int i = 0; i < count; i++) GL30C.glBindBufferBase(GL43C.GL_SHADER_STORAGE_BUFFER, i, 0);
	}

	private static void uniform(int index, GpuBufferSlice slice) {
		GL30C.glBindBufferRange(GL31C.GL_UNIFORM_BUFFER, index, ((GlBuffer) slice.buffer()).handle, slice.offset(), slice.length());
	}
}
