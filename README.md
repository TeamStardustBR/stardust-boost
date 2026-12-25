# Stardust Boost

Mod Fabric de otimização de FPS para Minecraft 26.1.2 (somente cliente). Não usa Sodium nem VulkanMod.

**Estado:** a primeira etapa de OpenGL funciona. Vulkan e Iris **ainda não** estão implementados;
veja as etapas em [docs/superpowers/specs](docs/superpowers/specs/2026-12-25-stardust-boost-design.md).

## O que já faz
- Monta o HUD no máximo 60 vezes por segundo e o redesenha direto da GPU nos outros quadros.
- Evita trocar de framebuffer entre passes que desenham no mesmo alvo.
- Remove a segunda limpeza da tela e o efeito de contorno quando nada está brilhando.

## Medições
GTX 1660 Super, Xeon E5-2620 v3, 1080p, 12 chunks, F3 fechado, 25/12/2026.
Havia outro Minecraft aberto: compare as colunas entre si, não os valores absolutos.

| Cena | Sem o mod | Com o mod | Ganho |
|---|---|---|---|
| Paisagem | 312 FPS | 356 FPS | +14% |
| 150 mobs | 450 FPS | 543 FPS | +21% |

## Uso
- Requer Java 25 e Fabric API. Compilar: `./gradlew build` (o jar sai em `build/libs`).
- No jogo: `/boostbench [segundos]` compara com e sem o mod.
- Desenvolvimento: `scripts/bench.sh [segundos] [mobs]` abre o jogo, mede e fecha.
