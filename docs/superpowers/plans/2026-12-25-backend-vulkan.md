# Backend Vulkan próprio

**Objetivo:** o jogo 26.1.2 roda em Vulkan pelo Stardust Boost, sem VulkanMod nem Sodium, com a mesma imagem do OpenGL e o
terreno próprio (indireto + corte de faces).

**Referência de comportamento:** `com.mojang.blaze3d.opengl.*` do jogo. Todo o GL está ali; fora dele só `Minecraft` cita `GlBackend`.

## Restrições
- Código próprio. Não consultar VulkanMod, Sodium nem o backend Vulkan do Minecraft 26.2.
- LWJGL 3.4.1 (`lwjgl-vulkan`, `lwjgl-vma`, `lwjgl-shaderc`), embutido no jar com nativos de Linux, Windows e macOS arm64/x64
  onde existirem. `lwjgl-vulkan` só tem nativo no macOS.
- Vulkan 1.3 + `VK_KHR_push_descriptor`, `multiDrawIndirect`, `drawIndirectFirstInstance`. Sem isso: `BackendCreationException`,
  e o jogo segue para o `GlBackend`, que continua na lista depois do nosso.
- OpenGL é o padrão. Vulkan só com `backend=vulkan` em `config/stardust-boost.properties`.
- Se o último início em Vulkan não chegou ao primeiro quadro, o próximo volta ao OpenGL e registra o motivo no log.
- ~~Com o Iris instalado, sempre OpenGL.~~ Desde 30/12/2026 o mod declara incompatibilidade com o Iris (`breaks` no `fabric.mod.json`).

## Decisões
- **Pacote:** `br.com.teamstardust.boost.vulkan`. Nenhuma classe LWJGL Vulkan carrega se o backend não for escolhido.
- **Escolha:** mixin em `Minecraft.<init>` põe o nosso backend antes do `GlBackend` no array.
- **Janela:** `GLFW_CLIENT_API = GLFW_NO_API`; superfície por `glfwCreateWindowSurface`.
- **Orientação:** sem inverter o viewport. y=-1 cai na linha 0 da imagem, igual à memória do GL, então UVs, recorte e leitura de
  pixels não mudam. A face frontal passa a ser `CLOCKWISE`. Só a cópia para a tela inverte o eixo y.
- **Profundidade:** `isZZeroToOne()` retorna `false`, e o fim do `main` do vértice ganha `gl_Position.z = (gl_Position.z + gl_Position.w) * 0.5`.
  Shaders do jogo e de resource packs podem ter z fixo no intervalo do GL.
- **Shaders:** GLSL 330 → pré-processado pelo shaderc → reescrito → SPIR-V. A reescrita troca a versão para 450, dá `location` às
  entradas do vértice pela ordem do `VertexFormat`, às variáveis entre estágios pelo **nome**, e `binding` a blocos e samplers pelo nome;
  `gl_VertexID` vira `gl_VertexIndex` e `gl_InstanceID` vira `gl_InstanceIndex`. É lógica pura, com teste unitário.
- **Recursos:** push descriptors, um set. `isamplerBuffer` usa buffer view.
- **Imagens:** sempre em `VK_IMAGE_LAYOUT_GENERAL`, com barreira global entre passes. `shortcut:` perde compressão em AMD/Intel.
- **Passes:** dynamic rendering. Uma limpeza seguida de um passe no mesmo alvo vira `loadOp=CLEAR` quando for simples.
- **Buffers:** VMA. Mapeáveis ficam mapeados o tempo todo, em memória visível à CPU; os outros na memória da placa, com envio por área de
  preparo circular na ordem dos comandos. `mapBuffer` não sincroniza, como no GL do jogo (o `MappableRingBuffer` usa fences).
- **Destruição:** recurso fechado só é liberado quando a GPU passa do último envio que podia usá-lo (semáforo timeline).
- **Fences:** `createFence` guarda o valor timeline do envio atual; esperar por ele envia antes os comandos pendentes.
- **Apresentação:** vsync = `FIFO`; sem vsync = `IMMEDIATE`, senão `MAILBOX`. Recria a swapchain em `OUT_OF_DATE`, redimensionamento e troca
  de vsync; janela minimizada não apresenta.

## Threads
- **Envio e apresentação** (`vkQueueSubmit2`, `vkAcquireNextImageKHR`, `vkQueuePresentKHR`) numa thread própria, com fila curta: a principal grava
  o próximo quadro enquanto o driver trabalha. No máximo 2 quadros na fila, para não aumentar o atraso dos comandos do jogador.
- **Compilação de pipelines** em um pool; `precompilePipeline` só espera o resultado quando ele é usado.
- **Lista do terreno** dividida entre threads só se a medição mostrar ganho: abaixo de alguns milhares de seções a divisão custa mais do que rende.

## Terreno
`TerrainRenderer` separa o que é comum (coleta, lotes, cache) do desenho. No Vulkan: `vkCmdDrawIndexedIndirect` com os mesmos comandos de 20
bytes e o mesmo atributo por instância (location 10, divisor 1).

## Pronto quando
1. `scripts/bench.sh 3 0 -Pbackend=vulkan` entra no mundo, mede e fecha sozinho, sem mensagem das validation layers.
2. A captura em Vulkan é igual à do OpenGL na mesma cena, com diferenças de no máximo 2 níveis de cor, fora animações.
3. Recarregar recursos, ir ao Nether e voltar, redimensionar e alternar vsync funcionam.
4. Sem Vulkan disponível, o jogo abre em OpenGL.
5. Em OpenGL nada muda: mesmos FPS e mesma imagem.
