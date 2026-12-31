package br.com.teamstardust.boost;

/** Implementada em CompiledSectionMesh: onde os dados da seção estavam na última busca. */
public interface CachedMesh {
	TerrainRenderer.Geometry stardust$geometry();

	void stardust$geometry(TerrainRenderer.Geometry geometry);

	/** Um item por camada; nulo na translúcida, que é desenhada em ordem de distância. */
	FaceGroups[] stardust$faces();

	/** Menor caixa, relativa à seção, com todos os vértices de todas as camadas; nula se não há nenhuma. */
	float[] stardust$bounds();

	Animations.Usage[] stardust$animated();

	/** O texto das placas desta malha; nulo se não há placa que o mod escreva. */
	SignTexts.Texts stardust$signTexts();
}
