package br.com.teamstardust.boost.vulkan;

import static org.lwjgl.util.shaderc.Shaderc.*;

import java.nio.ByteBuffer;
import java.util.List;
import org.lwjgl.system.MemoryUtil;

/** GLSL → SPIR-V pelo shaderc. Pode ser chamado de várias threads. */
public final class ShaderCompiler {
	public record Spirv(ByteBuffer vertex, ByteBuffer fragment, ShaderRewriter.Program program) implements AutoCloseable {
		@Override
		public void close() {
			MemoryUtil.memFree(vertex);
			MemoryUtil.memFree(fragment);
		}
	}

	public static final class Failure extends Exception {
		Failure(String message) {
			super(message);
		}
	}

	private static final long COMPILER = shaderc_compiler_initialize();

	private ShaderCompiler() {}

	/** As duas fontes já vêm com os imports resolvidos e os defines injetados. */
	public static Spirv compile(String name, String vertexSource, String fragmentSource, List<String> attributes) throws Failure {
		var program = ShaderRewriter.rewrite(
			preprocess(name + ".vsh", vertexSource, shaderc_vertex_shader),
			preprocess(name + ".fsh", fragmentSource, shaderc_fragment_shader),
			attributes);
		ByteBuffer vertex = spirv(name + ".vsh", program.vertex(), shaderc_vertex_shader);
		try {
			return new Spirv(vertex, spirv(name + ".fsh", program.fragment(), shaderc_fragment_shader), program);
		} catch (Failure e) {
			MemoryUtil.memFree(vertex);
			throw e;
		}
	}

	/** Compute de shader pack: já vem traduzido; o pré-processador só limpa o texto antes do ajuste para Vulkan. */
	public static Spirv compute(String name, String source) throws Failure {
		var program = ShaderRewriter.rewriteCompute(preprocess(name + ".csh", source, shaderc_compute_shader));
		return new Spirv(spirv(name + ".csh", program.vertex(), shaderc_compute_shader), null, program);
	}

	/** Também usado pelos shader packs para resolver os #if antes de traduzir. */
	public static String preprocess(String name, String source, int kind) throws Failure {
		long result = run(name, source, kind, true);
		try {
			return MemoryUtil.memUTF8(shaderc_result_get_bytes(result));
		} finally {
			shaderc_result_release(result);
		}
	}

	static ByteBuffer spirv(String name, String source, int kind) throws Failure {
		long result = run(name, source, kind, false);
		try {
			ByteBuffer bytes = shaderc_result_get_bytes(result);
			ByteBuffer copy = MemoryUtil.memAlloc(bytes.remaining());
			return copy.put(bytes).flip();
		} finally {
			shaderc_result_release(result);
		}
	}

	private static long run(String name, String source, int kind, boolean preprocess) throws Failure {
		long options = shaderc_compile_options_initialize();
		ByteBuffer text = MemoryUtil.memUTF8(source, false);
		ByteBuffer file = MemoryUtil.memUTF8(name);
		ByteBuffer entry = MemoryUtil.memUTF8("main");
		try {
			shaderc_compile_options_set_target_env(options, shaderc_target_env_vulkan, shaderc_env_version_vulkan_1_3);
			if (!preprocess) shaderc_compile_options_set_optimization_level(options, shaderc_optimization_level_performance);
			long result = preprocess
				? shaderc_compile_into_preprocessed_text(COMPILER, text, kind, file, entry, options)
				: shaderc_compile_into_spv(COMPILER, text, kind, file, entry, options);
			if (shaderc_result_get_compilation_status(result) != shaderc_compilation_status_success) {
				String message = shaderc_result_get_error_message(result);
				shaderc_result_release(result);
				throw new Failure(message);
			}
			return result;
		} finally {
			shaderc_compile_options_release(options);
			MemoryUtil.memFree(text);
			MemoryUtil.memFree(file);
			MemoryUtil.memFree(entry);
		}
	}
}
