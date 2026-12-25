package br.com.teamstardust.boost;

/** Implementada em CompiledSectionMesh: onde os dados da seção estavam na última busca. */
public interface CachedMesh {
	TerrainRenderer.Geometry stardust$geometry();

	void stardust$geometry(TerrainRenderer.Geometry geometry);

	/** Um item por camada; nulo na translúcida, que é desenhada em ordem de distância. */
	FaceGroups[] stardust$faces();
}
