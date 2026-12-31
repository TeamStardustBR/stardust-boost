#!/usr/bin/env bash
# Uso: scripts/bench.sh [segundos por trecho] [mobs] [args extras do gradle]
# -Pbase=etapa1: nos trechos "sem" desliga só o terreno próprio, mantendo as otimizações da etapa 1.
# -Pbase=terreno: desliga só o corte de faces de costas.
# -Pbase=entidades: desliga só o corte de entidades escondidas.
# -Pbase=visao: desliga só o corte de seções fora da tela.
# -Pload=N: em vez de FPS, mede o carregamento do terreno em N lugares novos e depois do disco (-Pload.start=K para outros lugares).
# -Psala=1: fecha o jogador numa sala de pedra, com os mobs e 210 baús do lado de fora.
# -Pbase=modelos: desliga só os baús, camas, shulkers e placas na malha do terreno.
# -Pbase=textos: desliga só o texto pronto das placas.
# -Pbase=vertices: desliga só a escrita própria dos vértices das entidades.
# -Pbase=folhas: desliga só o corte das faces entre folhas. -Pbioma=dark_forest: mede sobre a copa do bioma mais próximo.
# -Pbase=fila: desliga só o limite de quadros na fila da placa.
# -Pbase=itens: desliga só a escrita própria dos vértices dos itens. -Pitens=1: 600 itens parados no chão.
# -Pbase=particulas: desliga só a escrita das partículas e a luz guardada nelas. -Pparticulas=1: 6000 partículas em volta.
# -Pbase=nomes: desliga só os vértices prontos dos nomes e textos flutuantes. -Pnomes=1: 200 nomes e 150 text_display.
# -Pbase=animacoes: desliga só a pausa das texturas animadas fora de uso.
# -Pbase=envio: desliga só o envio dos vértices por buffers mapeados.
# -Pbaus=1: depósito no alto com 1200 baús à vista.
# -Pmoveis=1: 1200 camas, shulkers e placas à vista; ou só alguns: cama,shulker,placa,branco (placa sem texto).
# -Pbase=morros: desliga só o corte de terreno atrás dos morros. -Phills=always: nunca desliga sozinho.
# -Pbackend=vulkan: mede no Vulkan.
# Abre o jogo, mede sem/com o mod e fecha sozinho.
set -euo pipefail
cd "$(dirname "$0")/.."
segundos=${1:-3} mobs=${2:-0}
dir=run
mkdir -p "$dir"
[ -f "$dir/options.txt" ] || printf '%s\n' enableVsync:false maxFps:260 renderDistance:12 'inactivityFpsLimit:"minimized"' \
	pauseOnLostFocus:false onboardAccessibility:false tutorialStep:none narrator:0 joinedFirstServer:true soundCategory_master:0.0 > "$dir/options.txt"
# toda rodada parte do mesmo mundo: mobs e chunks de uma rodada mudariam o resultado da seguinte
mundo=$dir/saves/stardust-bench limpo=$dir/stardust-bench-limpo
if [ -d "$limpo" ]; then rm -rf "$mundo" && cp -r "$limpo" "$mundo"
elif [ -d "$mundo" ]; then cp -r "$mundo" "$limpo"; fi
./gradlew runClient --console=plain -Pbench="$segundos" -Pmobs="$mobs" "${@:3}" > "$dir/bench.log" 2>&1 || { tail -40 "$dir/bench.log"; exit 1; }
grep -o 'BENCH.*' "$dir/bench.log" || { tail -40 "$dir/bench.log"; exit 1; }
