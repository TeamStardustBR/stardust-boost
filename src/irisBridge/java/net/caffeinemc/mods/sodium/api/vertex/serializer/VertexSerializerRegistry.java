package net.caffeinemc.mods.sodium.api.vertex.serializer;

import com.mojang.blaze3d.vertex.VertexFormat;

public interface VertexSerializerRegistry {
	/** Os conversores só serviriam ao caminho de vértices do Sodium, que não existe aqui. */
	VertexSerializerRegistry INSTANCE = (source, destination, serializer) -> {};

	static VertexSerializerRegistry instance() {
		return INSTANCE;
	}

	void registerSerializer(VertexFormat source, VertexFormat destination, VertexSerializer serializer);
}
