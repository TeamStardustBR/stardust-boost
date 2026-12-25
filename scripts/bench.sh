#!/usr/bin/env bash
# Uso: scripts/bench.sh [segundos por trecho] [mobs] [args extras do gradle]
# -Pbase=etapa1: nos trechos "sem" desliga só o terreno próprio, mantendo as otimizações da etapa 1.
# -Pbase=terreno: desliga só o corte de faces de costas.
# -Pbase=entidades: desliga só o corte de entidades escondidas.
# -Pbase=visao: desliga só o corte de seções fora da tela.
# -Pload=N: em vez de FPS, mede o carregamento do terreno em N lugares novos e depois do disco (-Pload.start=K para outros lugares).
# Abre o jogo, mede sem/com o mod e fecha sozinho.
set -euo pipefail
cd "$(dirname "$0")/.."
segundos=${1:-3} mobs=${2:-0}
dir=run
mkdir -p "$dir"
[ -f "$dir/options.txt" ] || printf '%s\n' enableVsync:false maxFps:260 renderDistance:12 'inactivityFpsLimit:"minimized"' \
	pauseOnLostFocus:false onboardAccessibility:false tutorialStep:none narrator:0 joinedFirstServer:true soundCategory_master:0.0 > "$dir/options.txt"
./gradlew runClient --console=plain -Pbench="$segundos" -Pmobs="$mobs" "${@:3}" > "$dir/bench.log" 2>&1 || { tail -40 "$dir/bench.log"; exit 1; }
grep -o 'BENCH.*' "$dir/bench.log" || { tail -40 "$dir/bench.log"; exit 1; }
