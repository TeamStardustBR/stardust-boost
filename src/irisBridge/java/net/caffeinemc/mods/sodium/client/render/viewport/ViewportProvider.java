package net.caffeinemc.mods.sodium.client.render.viewport;

/** Implementada pelos frustums de sombra do Iris: o verificador da JVM os carrega mesmo sem shaders. */
public interface ViewportProvider {
	Viewport sodium$createViewport();
}
