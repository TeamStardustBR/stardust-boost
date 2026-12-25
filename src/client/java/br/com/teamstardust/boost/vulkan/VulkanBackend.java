package br.com.teamstardust.boost.vulkan;

import static org.lwjgl.vulkan.KHRPortabilityEnumeration.*;
import static org.lwjgl.vulkan.KHRPushDescriptor.VK_KHR_PUSH_DESCRIPTOR_EXTENSION_NAME;
import static org.lwjgl.vulkan.KHRSurface.vkDestroySurfaceKHR;
import static org.lwjgl.vulkan.KHRSwapchain.VK_KHR_SWAPCHAIN_EXTENSION_NAME;
import static org.lwjgl.vulkan.VK13.*;

import com.mojang.blaze3d.GLFWErrorCapture;
import com.mojang.blaze3d.shaders.GpuDebugOptions;
import com.mojang.blaze3d.shaders.ShaderSource;
import com.mojang.blaze3d.systems.BackendCreationException;
import com.mojang.blaze3d.systems.GpuBackend;
import com.mojang.blaze3d.systems.GpuDevice;
import java.util.ArrayList;
import java.util.List;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWVulkan;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK;
import org.lwjgl.vulkan.VkApplicationInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkDeviceCreateInfo;
import org.lwjgl.vulkan.VkDeviceQueueCreateInfo;
import org.lwjgl.vulkan.VkExtensionProperties;
import org.lwjgl.vulkan.VkInstance;
import org.lwjgl.vulkan.VkInstanceCreateInfo;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceFeatures;
import org.lwjgl.vulkan.VkPhysicalDeviceFeatures2;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties;
import org.lwjgl.vulkan.VkPhysicalDeviceVulkan12Features;
import org.lwjgl.vulkan.VkPhysicalDeviceVulkan13Features;
import org.lwjgl.vulkan.VkQueueFamilyProperties;

public final class VulkanBackend implements GpuBackend {
	/** Se a criação do dispositivo falhar, o GLFW precisa continuar de pé para o OpenGL. */
	public static boolean keepGlfw;
	private final Runnable onFirstPresent;

	record Context(VkInstance instance, VkPhysicalDevice physical, VkDevice device, int queueFamily, long surface,
			boolean anisotropy, boolean wireframe, boolean fragmentStores, List<String> extensions) {}

	private record Candidate(VkPhysicalDevice physical, int queueFamily, boolean discrete) {}

	public VulkanBackend(Runnable onFirstPresent) {
		this.onFirstPresent = onFirstPresent;
	}

	/**
	 * Verificado antes de o jogo criar a janela: depois disso, cair para o OpenGL é mais arriscado.
	 *
	 * @return nulo se há um dispositivo que serve, ou o motivo
	 */
	public static String unavailable() {
		try {
			VkInstance instance = createInstance();
			try {
				pick(instance);
				return null;
			} finally {
				vkDestroyInstance(instance, null);
			}
		} catch (BackendCreationException e) {
			return e.getMessage();
		} catch (Throwable e) { // sem loader, sem nativos
			return e.toString();
		}
	}

	@Override
	public String getName() {
		return "Vulkan";
	}

	@Override
	public void setWindowHints() {
		GLFW.glfwDefaultWindowHints();
		GLFW.glfwWindowHint(GLFW.GLFW_CLIENT_API, GLFW.GLFW_NO_API);
	}

	@Override
	public void handleWindowCreationErrors(GLFWErrorCapture.Error error) throws BackendCreationException {
		keepGlfw = true;
		throw new BackendCreationException(error == null ? "Failed to create window" : error.toString());
	}

	@Override
	public GpuDevice createDevice(long window, ShaderSource defaultShaderSource, GpuDebugOptions debugOptions) {
		try {
			Context context = create(window);
			int[] max = {maxTextureSize(context.physical)};
			GLFW.glfwSetWindowSizeLimits(window, -1, -1, max[0], max[0]);
			return new GpuDevice(new VulkanDevice(context, window, defaultShaderSource, onFirstPresent));
		} catch (Exception e) {
			keepGlfw = true;
			throw sneaky(e instanceof BackendCreationException b ? b : new BackendCreationException(e.toString()));
		}
	}

	/** {@code createDevice} não declara a exceção que o laço de backends do jogo captura. */
	@SuppressWarnings("unchecked")
	private static <E extends Throwable> E sneaky(Throwable e) throws E {
		throw (E) e;
	}

	private static int maxTextureSize(VkPhysicalDevice physical) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var properties = VkPhysicalDeviceProperties.calloc(stack);
			vkGetPhysicalDeviceProperties(physical, properties);
			return properties.limits().maxImageDimension2D();
		}
	}

	private static VkInstance createInstance() throws BackendCreationException {
		if (!GLFWVulkan.glfwVulkanSupported()) throw new BackendCreationException("GLFW não encontrou o Vulkan");
		if (VK.getInstanceVersionSupported() < VK_API_VERSION_1_3) throw new BackendCreationException("Vulkan 1.3 ausente");
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var required = GLFWVulkan.glfwGetRequiredInstanceExtensions();
			if (required == null) throw new BackendCreationException("GLFW não sabe criar superfícies Vulkan");
			var count = stack.mallocInt(1);
			vkEnumerateInstanceExtensionProperties((String) null, count, null);
			var available = VkExtensionProperties.malloc(count.get(0));
			boolean portability;
			try {
				vkEnumerateInstanceExtensionProperties((String) null, count, available);
				portability = available.stream().anyMatch(e -> e.extensionNameString().equals(VK_KHR_PORTABILITY_ENUMERATION_EXTENSION_NAME));
			} finally {
				available.free();
			}
			var names = stack.mallocPointer(required.remaining() + (portability ? 1 : 0));
			names.put(required.duplicate());
			if (portability) names.put(stack.UTF8(VK_KHR_PORTABILITY_ENUMERATION_EXTENSION_NAME));
			var application = VkApplicationInfo.calloc(stack).sType$Default().pApplicationName(stack.UTF8("Minecraft"))
				.pEngineName(stack.UTF8("Stardust Boost")).apiVersion(VK_API_VERSION_1_3);
			var info = VkInstanceCreateInfo.calloc(stack).sType$Default().pApplicationInfo(application).ppEnabledExtensionNames(names.flip())
				.flags(portability ? VK_INSTANCE_CREATE_ENUMERATE_PORTABILITY_BIT_KHR : 0);
			var out = stack.mallocPointer(1);
			int result = vkCreateInstance(info, null, out);
			if (result != VK_SUCCESS) throw new BackendCreationException("vkCreateInstance: VkResult " + result);
			return new VkInstance(out.get(0), info);
		}
	}

	private static List<String> extensions(VkPhysicalDevice physical) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var count = stack.mallocInt(1);
			vkEnumerateDeviceExtensionProperties(physical, (String) null, count, null);
			var properties = VkExtensionProperties.malloc(count.get(0));
			try {
				vkEnumerateDeviceExtensionProperties(physical, (String) null, count, properties);
				return properties.stream().map(VkExtensionProperties::extensionNameString).toList();
			} finally {
				properties.free();
			}
		}
	}

	private static Candidate pick(VkInstance instance) throws BackendCreationException {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var count = stack.mallocInt(1);
			vkEnumeratePhysicalDevices(instance, count, null);
			if (count.get(0) == 0) throw new BackendCreationException("Nenhum dispositivo Vulkan");
			var devices = stack.mallocPointer(count.get(0));
			vkEnumeratePhysicalDevices(instance, count, devices);
			Candidate best = null;
			for (int i = 0; i < count.get(0); i++) {
				var physical = new VkPhysicalDevice(devices.get(i), instance);
				var properties = VkPhysicalDeviceProperties.calloc(stack);
				vkGetPhysicalDeviceProperties(physical, properties);
				if (properties.apiVersion() < VK_API_VERSION_1_3) continue;
				List<String> extensions = extensions(physical);
				if (!extensions.contains(VK_KHR_SWAPCHAIN_EXTENSION_NAME) || !extensions.contains(VK_KHR_PUSH_DESCRIPTOR_EXTENSION_NAME)) continue;
				var features = VkPhysicalDeviceFeatures.calloc(stack);
				vkGetPhysicalDeviceFeatures(physical, features);
				if (!features.multiDrawIndirect() || !features.drawIndirectFirstInstance()) continue;
				vkGetPhysicalDeviceQueueFamilyProperties(physical, count, null);
				var families = VkQueueFamilyProperties.calloc(count.get(0), stack);
				vkGetPhysicalDeviceQueueFamilyProperties(physical, count, families);
				int family = -1;
				for (int f = 0; f < families.capacity() && family < 0; f++) {
					if ((families.get(f).queueFlags() & VK_QUEUE_GRAPHICS_BIT) != 0 && families.get(f).timestampValidBits() > 0
							&& GLFWVulkan.glfwGetPhysicalDevicePresentationSupport(instance, physical, f)) family = f;
				}
				boolean discrete = properties.deviceType() == VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU;
				if (family >= 0 && (best == null || (discrete && !best.discrete))) best = new Candidate(physical, family, discrete);
				count.put(0, devices.capacity());
			}
			if (best == null) throw new BackendCreationException("Nenhuma GPU com Vulkan 1.3, push descriptor e desenho indireto");
			return best;
		}
	}

	private static Context create(long window) throws BackendCreationException {
		VkInstance instance = createInstance();
		long surface = 0;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			Candidate candidate = pick(instance);
			var out = stack.mallocLong(1);
			int result = GLFWVulkan.glfwCreateWindowSurface(instance, window, null, out);
			if (result != VK_SUCCESS) throw new BackendCreationException("glfwCreateWindowSurface: VkResult " + result);
			surface = out.get(0);

			var supported = VkPhysicalDeviceFeatures.calloc(stack);
			vkGetPhysicalDeviceFeatures(candidate.physical, supported);
			// encadeados por endereço: o pNext(struct) do LWJGL sobrescreve o pNext da struct passada e desligava os recursos
			// demote: é no que o shaderc transforma o discard
			var features13 = VkPhysicalDeviceVulkan13Features.calloc(stack).sType$Default().dynamicRendering(true).synchronization2(true)
				.shaderDemoteToHelperInvocation(true);
			var features12 = VkPhysicalDeviceVulkan12Features.calloc(stack).sType$Default().timelineSemaphore(true).pNext(features13.address());
			var features = VkPhysicalDeviceFeatures2.calloc(stack).sType$Default().pNext(features12.address());
			features.features().multiDrawIndirect(true).drawIndirectFirstInstance(true)
				.samplerAnisotropy(supported.samplerAnisotropy()).fillModeNonSolid(supported.fillModeNonSolid())
				.fragmentStoresAndAtomics(supported.fragmentStoresAndAtomics())
				// shader packs: alvos com máscaras de escrita diferentes no mesmo passe
				.independentBlend(supported.independentBlend());

			List<String> enabled = new ArrayList<>(List.of(VK_KHR_SWAPCHAIN_EXTENSION_NAME, VK_KHR_PUSH_DESCRIPTOR_EXTENSION_NAME));
			if (extensions(candidate.physical).contains("VK_KHR_portability_subset")) enabled.add("VK_KHR_portability_subset");
			var names = stack.mallocPointer(enabled.size());
			enabled.forEach(name -> names.put(stack.UTF8(name)));
			var queue = VkDeviceQueueCreateInfo.calloc(1, stack).sType$Default().queueFamilyIndex(candidate.queueFamily).pQueuePriorities(stack.floats(1));
			var info = VkDeviceCreateInfo.calloc(stack).sType$Default().pNext(features.address()).pQueueCreateInfos(queue).ppEnabledExtensionNames(names.flip());
			var pointer = stack.mallocPointer(1);
			result = vkCreateDevice(candidate.physical, info, null, pointer);
			if (result != VK_SUCCESS) throw new BackendCreationException("vkCreateDevice: VkResult " + result);
			return new Context(instance, candidate.physical, new VkDevice(pointer.get(0), candidate.physical, info), candidate.queueFamily, surface,
				supported.samplerAnisotropy(), supported.fillModeNonSolid(), supported.fragmentStoresAndAtomics(), List.copyOf(enabled));
		} catch (Throwable e) {
			if (surface != 0) vkDestroySurfaceKHR(instance, surface, null);
			vkDestroyInstance(instance, null);
			throw e;
		}
	}
}
