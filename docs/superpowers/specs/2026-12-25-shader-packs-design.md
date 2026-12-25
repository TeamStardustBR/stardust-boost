# Shader packs no próprio mod: desenho

**Objetivo:** carregar os shader packs feitos para Iris/OptiFine (`shaderpacks/*.zip`) sem o Iris, em OpenGL e em Vulkan.
**Por quê:** o mod deve ser autônomo, e o Iris não roda em Vulkan nem sem o Sodium.

## Regras
- Código próprio, escrito a partir da documentação pública do formato e do que os pacotes pedem. Não copiar código do Iris (LGPL) nem do Sodium.
- Nenhum pacote vai dentro do mod nem do repositório; o jogador instala os seus.
- Sem pacote ativo, nada muda: mesmo caminho de desenho, mesmo FPS, mesma imagem.
- Pacote que falha em compilar não derruba o jogo: o mod volta ao visual normal e diz qual programa falhou.

## O que os pacotes instalados exigem
| Pacote | GLSL | Buffers de cor | Além do básico |
|---|---|---|---|
| MakeUp UltraFast 9.5c | 120 | 4 | nada: sem compute, imagens ou SSBO |
| BSL 10.1.3 | 120 | 10 | 3 compute e imagens (opcionais) |
| Solas 3.7 | 130 | 8 | 3 compute e imagens (opcionais) |
| Complementary Reimagined/Unbound 5.8.1 | 130 | 12 | 3 compute, imagens e SSBO (opcionais) |
| Spooklementary 2.0.4 | 130 | 9 | igual ao Complementary |
| Photon 1.3b | 400 | 17 | 10 compute, imagens, passes de cálculo (`setup`, `prepare`) |

Nenhum usa geometry shader nem tesselação: ficam fora. "Opcionais" = declarados em `iris.features.optional`.
Todos usam o GLSL antigo (`gl_Vertex`, `ftransform`, `gl_FragData`), que nem o contexto do jogo (3.3 core) nem o Vulkan aceitam: a tradução é
obrigatória nos dois modos.

## Abordagens
1. **Traduzir para o GLSL do jogo e desenhar pelas interfaces do jogo (escolhida).** Uma tradução e um fluxo de passes; o backend Vulkan
   próprio já converte GLSL 330 para SPIR-V. Só compute, imagens e SSBO precisam de código por backend.
2. OpenGL direto com contexto de compatibilidade, e Vulkan à parte. Menos tradução no OpenGL, mas dois renderizadores para manter.
3. Embutir o Iris: não tem Vulkan e depende do Sodium.

## Partes
- **Pacote:** lê o zip, resolve `#include`, opções e perfis, `shaders.properties`, `block/item/entity.properties` e programas por dimensão, com
  a cadeia de reserva (`gbuffers_terrain` → `gbuffers_textured_lit` → `gbuffers_textured` → `gbuffers_basic`).
- **Tradutor:** GLSL 120 a 430 para 330 core. Texto próprio, sem dependência nova. Uniforms soltos viram um bloco `std140`.
- **Uniforms:** câmera atual e anterior, sol, sombra, tempo, clima, jogador, e os personalizados (`uniform.*`, `variable.*`).
- **Alvos:** `colortex` com formato, limpeza e escala do pacote e troca dupla entre passes; `depthtex0..2`; `shadowtex`, `shadowcolor`.
- **Geometria:** terreno com `mc_Entity`, `mc_midTexCoord`, `at_tangent` e normal (vértice maior só com pacote ativo); entidades, mão, céu,
  clima e água nos programas `gbuffers_*`.
- **Passes:** `shadow` → `prepare` → opacos → `deferred` → translúcidos → `composite` → `final`.
- **Escolha:** `shaderpack=` no arquivo de configuração na etapa 2; tela dentro do jogo na etapa 5.

## Etapas
Cada uma só fecha com o critério cumprido em OpenGL e Vulkan.
1. **Pacote e tradutor.** Todos os programas dos 7 zips instalados traduzidos e compilados pelo driver OpenGL e pelo shaderc, sem abrir mundo.
2. **MakeUp no jogo.** Terreno, água, entidades, mão, céu, sombra e pós-processamento.
3. **BSL, Solas, Complementary e Spooklementary,** com os recursos opcionais desligados.
4. **Compute, imagens e SSBO:** luz colorida e Photon.
5. **Tela de escolha e opções** dos pacotes.

## Conferência
- Imagem comparada com a do Iris na mesma cena e pacote, numa instalação separada só para isso. Alvo: mesma aparência, não pixel idêntico.
- FPS com pacote, em OpenGL e Vulkan, e sem pacote antes e depois (não pode cair).

## Limites e riscos
- Shaders pesam na placa: o mapa é desenhado de novo para as sombras e há vários passes de tela cheia. O FPS fica bem abaixo do sem shaders.
- O corte atrás dos morros vale para a câmera, não para o passe de sombra.
- Fora do escopo: Distant Horizons (`dh_*`), Create/Colorwheel (`clrwl_*`), texturas PBR no começo, geometry shader.
- Pacotes fora da lista podem usar recursos ainda não cobertos.

## Andamento
**Etapa 1 feita.** Com as opções padrão, os 628 programas ativos dos 7 pacotes compilam e ligam no driver OpenGL (NVIDIA) e viram SPIR-V; o mesmo com
os recursos opcionais e a luz colorida ligados (649). Repetir: `./gradlew test -Pshaderpacks=<pasta>`. Compilar não prova que a imagem sai certa.

A resolver na etapa 2:
- Uniform com valor inicial (`uniform float x = 192.0;`, em Complementary e Spooklementary) perde o valor ao entrar no bloco; quem preenche dá o padrão.
- O Vulkan do mod ainda não vincula imagens nem SSBO, e o Photon pode passar do limite de push descriptors.
- Confirmar os números de `MC_RENDER_STAGE_*`; `IRIS_VERSION` não é definida.
- Sem teste em Mesa, AMD e Intel, que são mais rígidos que a NVIDIA.
