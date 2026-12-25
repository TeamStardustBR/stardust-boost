# Stardust Boost: desenho

Mod Fabric de otimização para Minecraft 26.1.2, da Team Stardust.

## Objetivo
- Maior ganho de FPS **medido**. 5 mil FPS é a direção, não uma promessa: são 0,2 ms por quadro.
- OpenGL e Vulkan próprios, sem Sodium nem VulkanMod.
- Iris funcionando sem o Sodium instalado, com a ponte dentro deste mod.

## Regras
- Só entra otimização com ganho medido por `scripts/bench.sh` e imagem conferida com e sem o mod.
- O contador de FPS nunca é inflado: todo quadro contado renderiza o mundo.
- Não copiar código do Sodium: a licença dele (Polyform Shield) não permite um concorrente.

## Abordagens consideradas
1. Complementar Sodium/Iris/VulkanMod: menos trabalho, mas recusada; o mod deve ser autônomo.
2. **Renderizador próprio sobre as interfaces do jogo (escolhida).** O 26.1.2 já separa o jogo da API
   gráfica (`GpuBackend`, `GpuDeviceBackend`, `CommandEncoderBackend`, `RenderPassBackend`).

## Etapas
1. **Desperdícios do jogo em OpenGL (feita).** HUD reaproveitado, trocas de framebuffer, limpeza dupla, contorno vazio.
2. **Terreno próprio em OpenGL (feita).** Uma chamada indireta por lote. Ganha com 24 chunks; com 12 chunks em 1080p a GPU
   já está em 100% e o FPS médio não sobe. As faces de cada seção
   são agrupadas por direção ao montar a malha, e os grupos de costas para a câmera não são enviados: +14% com 12 chunks
   e +35% com 24. A camada translúcida fica de fora, porque depende da ordem de distância.
3. **Ponte Iris (pausada).** O Iris 1.11.4 exige `sodium 0.9.x`; 55 das 960 classes dele usam 126 classes do Sodium,
   quase todas do terreno. O mod declara `provides: sodium` e implementa essas classes sobre a etapa 2, por isso
   vem depois dela. Só OpenGL. Risco: atualizações do Iris podem quebrar a ponte.
4. **Backend Vulkan próprio (feita).** Implementa as interfaces acima com LWJGL Vulkan, VMA e shaderc, escolhido em
   `config/stardust-boost.properties` e com volta automática ao OpenGL se falhar. Shaders do Iris não rodam nele.
5. **Cortes de visibilidade e carregamento.** Entidades escondidas, seções fora da tela e mais chunks por vez no mundo local (feitos).
