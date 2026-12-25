# Stardust Boost

Mod Fabric de otimização de FPS para Minecraft 26.1.2 (somente cliente). Não usa Sodium nem VulkanMod.

**Estado:** as duas primeiras etapas, em OpenGL, funcionam. Vulkan e Iris **ainda não** estão implementados;
veja as etapas em [docs/superpowers/specs](docs/superpowers/specs/2026-12-25-stardust-boost-design.md).

## O que já faz
- Monta o HUD no máximo 60 vezes por segundo e o redesenha direto da GPU nos outros quadros.
- Evita trocar de framebuffer entre passes que desenham no mesmo alvo.
- Remove a segunda limpeza da tela e o efeito de contorno quando nada está brilhando.
- Desenha o terreno com uma chamada indireta por lote, em vez de uma por seção. Sem suporte na GPU, usa o caminho do jogo.
- Não envia à GPU as faces de bloco viradas para o lado oposto da câmera.

## Medições
GTX 1660 Super, Xeon E5-2620 v3, 1080p, 12 chunks, F3 fechado, 25/12/2026.
Havia outro Minecraft aberto: compare as colunas entre si, não os valores absolutos.

| Cena | Sem o mod | Com o mod | Ganho |
|---|---|---|---|
| Paisagem | 312 FPS | 356 FPS | +14% |
| 150 mobs | 450 FPS | 543 FPS | +21% |

### Terreno próprio, isolado
Comparado às otimizações acima já ligadas (`-Pbase=etapa1`), sem outro jogo aberto:

| Cena | Ganho no FPS médio | 1% low |
|---|---|---|
| 1080p, 12 chunks | -1% e -2% (GPU em 100%) | 183→261 e 220→247 |
| 1080p, 24 chunks | +12% e +5% | 48→69 e 70→147 |
| 640x360, 12 chunks | +6% | 262→289 |

O terreno próprio economiza CPU. Quando a placa de vídeo é o limite, o FPS médio não sobe.

### Corte de faces, isolado
Comparado ao terreno próprio sem o corte (`-Pbase=terreno`), em 1080p:

| Cena | FPS médio | Ganho | 1% low |
|---|---|---|---|
| 12 chunks, rodada 1 | 632→721 | +14% | 253→237 |
| 12 chunks, rodada 2 | 626→713 | +14% | 234→259 |
| 24 chunks | 310→419 | +35% | 95→163 |

Tudo junto contra o jogo sem o mod, em 1080p e 12 chunks: 541→719 FPS (+33%), 1% low 201→266.

## Uso
- Requer Java 25 e Fabric API. Compilar: `./gradlew build` (o jar sai em `build/libs`).
- No jogo: `/boostbench [segundos]` compara com e sem o mod.
- Desenvolvimento: `scripts/bench.sh [segundos] [mobs]` abre o jogo, mede e fecha.
