# Terreno OpenGL próprio: plano

**Objetivo:** trocar o desenho seção a seção do jogo por um `glMultiDrawElementsIndirect` por lote.
**Spec:** `../specs/2026-12-25-stardust-boost-design.md`, etapa 2.

## Hoje (por quadro)
`LevelRenderer.prepareChunkRenders` faz, por seção visível e camada, buscas em HashMap e cria objetos `Draw`;
cada seção ganha um UBO, e `GlCommandEncoder.executeDrawMultiple` faz bind de UBO, VAO, índice e draw para cada uma.

## Desenho
- Só com OpenGL e `GL_ARB_multi_draw_indirect` + `GL_ARB_base_instance`; sem isso, ou com shader inválido,
  wireframe ou `StardustBoost.enabled == false`, vale o caminho original. Nunca quebrar: sempre há volta.
- **Shader:** derivado em tempo de execução do `minecraft:core/terrain` carregado (respeita resource packs, não
  copia código da Mojang). `ShaderManager.CompilationCache.getShaderSource` responde ao id
  `stardust-boost:core/terrain` com `TerrainShader.derive(fonte original, tipo)`:
  posição e visibilidade da seção saem do UBO `ChunkSection` e viram `layout(location = 10) in ivec4`
  (xyz = posição, w = bits do float), por instância. O fragmento recebe a visibilidade por `flat`.
  O UBO continua com `ModelViewMat` e `TextureSize`, escrito uma vez por quadro.
- **Pipelines:** três cópias (sólido, cutout, translúcido) idênticas às do jogo, trocando só os shaders.
- **Dados por quadro:** um buffer com `ivec4` por seção (16 bytes) e outro com comandos indiretos
  (20 bytes: count, instanceCount=1, firstIndex, baseVertex, baseInstance=índice da seção), enviados com
  `writeToBuffer` e sem mapeamento, para ficarem na memória de vídeo. Crescem em potência de dois.
- **Lotes:** por camada, agrupados por (vertex buffer, index buffer, tipo). Opacos: qualquer ordem entre buffers,
  de perto para longe. Translúcidos: de trás para frente; quebra de lote só quando o buffer muda, sem reordenar.
- **Sem HashMap por quadro:** cada `CompiledSectionMesh` guarda, por camada, onde seus dados estão. Uma época global
  em `UberGpuBuffer` muda a cada upload ou liberação e invalida o que foi guardado.
- **Execução:** `ChunkSectionsToRender.renderGroup` abre o mesmo passe do jogo e chama `drawMultipleIndexed` com
  uma `TerrainBatch` (Collection vazia). `GlCommandEncoder.executeDrawMultiple` reconhece o tipo, chama o
  `trySetup` original e emite a chamada indireta com VAO próprio.

## Pronto quando
1. `./gradlew build` passa, com teste unitário de `TerrainShader.derive` e da codificação dos comandos.
2. `scripts/bench.sh` mostra ganho com terreno próprio contra a etapa 1, sem erro de GL no log.
3. Capturas com e sem o mod iguais, com água (translúcido) na cena.
