# Stardust Boost

Mod Fabric de otimização de FPS para Minecraft 26.1.2 (somente cliente). Não usa Sodium nem VulkanMod.

**Estado:** OpenGL e Vulkan próprios funcionam, também com o jar final numa instalação sem Gradle. Não funciona junto com o Iris:
o Fabric avisa e não abre o jogo com os dois.
Etapas anteriores em [docs/superpowers/specs](docs/superpowers/specs/2026-12-25-stardust-boost-design.md).

## O que já faz
- Monta o HUD no máximo 60 vezes por segundo e o redesenha direto da GPU nos outros quadros.
- Evita trocar de framebuffer entre passes que desenham no mesmo alvo.
- Remove a segunda limpeza da tela e o efeito de contorno quando nada está brilhando.
- Desenha o terreno com uma chamada indireta por lote, em vez de uma por seção. Sem suporte na GPU, usa o caminho do jogo.
- Não envia à GPU as faces de bloco viradas para o lado oposto da câmera.
- Não envia à GPU seções do mapa fora da tela.
- Não desenha seções escondidas atrás de outro terreno: a GPU testa a caixa de cada uma no mesmo quadro. Desliga sozinho quando
  esconde pouco. Exige OpenGL com compute e SSBO, ou Vulkan com `fragmentStoresAndAtomics`.
- Não prepara nem desenha entidades, baús e placas totalmente atrás de blocos opacos (linhas traçadas em outra thread).
- Desenha baús, camas, shulkers e placas junto com o terreno. O que abre, fecha ou está sendo quebrado volta ao desenho do jogo.
  Passam a ser vistos além dos 64 blocos do jogo.
- Guarda o texto das placas pronto na placa de vídeo e só o refaz quando muda. Texto brilhante ou embaralhado continua no jogo.
- Não desenha as faces entre folhas vizinhas. De perto, as copas ficam mais vazadas do que no jogo.
- Escreve os vértices das entidades um cubo por vez, com os mesmos valores do jogo, e em OpenGL os envia por memória mapeada, sem a cópia do driver.
- Escreve de uma vez os vértices dos itens e das partículas, e lê a luz de cada partícula uma vez por tick.
- Guarda prontos os vértices dos nomes e dos textos flutuantes; texto ofuscado ou com contorno continua no jogo.
- Só redesenha as texturas animadas (água, lava, fogo, portal) que estão em uso; as outras voltam no quadro certo.
- Em OpenGL, deixa no máximo dois quadros na fila da placa, para o jogo não parar vários milissegundos de uma vez quando outro programa a ocupa.
- Carrega até 64 chunks ao mesmo tempo no mundo local, em vez de 4.
- Troca a tela de configurações de vídeo do jogo por outra, de tela inteira e fundo transparente, com os perfis Low, Medium e High (os três níveis do próprio jogo, com folhas transparentes também no Low).
- Oferece um backend Vulkan próprio, com thread de envio e apresentação e compilação de shaders em várias threads.

## Vulkan
O OpenGL é o padrão. Para usar Vulkan, crie `config/stardust-boost.properties` com `backend=vulkan` e reinicie.
Exige Vulkan 1.3 com push descriptors e desenho indireto. Se não houver suporte, ou se o último início em Vulkan não
chegou ao primeiro quadro, o jogo abre em OpenGL e o log diz o motivo. Depois de um início que falhou, o seguinte tenta Vulkan de novo.

## Medições
GTX 1660 Super, Xeon E5-2620 v3, janela de 1920x1014, 25/12/2026. FPS médio / 1% low.

### Mod completo contra o jogo sem o mod
Uma rodada de cada. "Sem" no Vulkan é o jogo original desenhando pelo backend Vulkan do mod.

| Cena | OpenGL sem | OpenGL com | Vulkan sem | Vulkan com |
|---|---|---|---|---|
| Paisagem, 12 chunks | 525/149 | **762/259** (+45%) | 620/179 | **856/311** (+38%) |
| Paisagem, 24 chunks | 280/77 | **597/181** (+113%) | 309/74 | **635/206** (+106%) |
| 12 chunks + 150 mobs | 447/118 | **552/231** (+24%) | 473/123 | **623/237** (+32%) |
| Sala fechada, 150 mobs e 210 baús fora | não medido | não medido | 307/76 | **1151/324** (+275%) |

### Corte atrás dos morros, isolado (`-Pbase=morros`)

| Cena | OpenGL | Vulkan |
|---|---|---|
| 24 chunks | 416/133 → 607/206 (+46%) | 432/115 → 609/224 (+41%) |
| 12 chunks | 715/253 → 756/254 (+6%) | 797/290 → 844/320 (+6%) |

As medições abaixo são de etapas anteriores, cada uma com o que existia na época.

### Etapa 1
12 chunks, F3 fechado. Havia outro Minecraft aberto: compare as colunas entre si, não os valores absolutos.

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

### OpenGL e Vulkan
Janela de 1920x1014, com o mod (FPS médio / 1% low):

| Cena | OpenGL | Vulkan |
|---|---|---|
| 12 chunks (2 rodadas) | 719/248 e 716/260 | 788/295 e 804/311 |
| 24 chunks | 420/162 | 451/177 |
| 12 chunks + 150 mobs | 583/168 | 656/231 |

### Cortes de visibilidade, isolados (OpenGL, 12 chunks)

| Corte | Cena | FPS médio | Ganho | 1% low |
|---|---|---|---|---|
| Fora da tela (`-Pbase=visao`) | Paisagem, 2 rodadas | 700→724 e 711→725 | +3% e +2% | 213→266 e 239→246 |
| Entidades (`-Pbase=entidades`) | Sala fechada, 150 mobs e 210 baús fora | 325→925 | +184% | 65→293 |
| Entidades | Campo aberto, 150 mobs | 550→580 | +5% (1 rodada) | 130→256 |

### Baús no terreno
Depósito com cerca de 1200 baús à vista (`-Pbaus=1`), 12 chunks, 26/12/2026, uma rodada de cada:

| Comparação | Sem | Com | Ganho |
|---|---|---|---|
| Só esta otimização (`-Pbase=modelos`), OpenGL | 121/63 | 1006/286 | +730% |
| Mod completo, OpenGL | 120/64 | 1000/280 | +735% |
| Mod completo, Vulkan | 126/62 | 1044/308 | +732% |

### Camas, shulkers e placas no terreno
Cerca de 1200 blocos à vista (`-Pmoveis=`), 12 chunks, 26/12/2026, uma rodada de cada. Por tipo, só esta otimização (`-Pbase=modelos`):

| Cena | Sem | Com | Ganho |
|---|---|---|---|
| Camas, OpenGL | 67/37 | 1261/292 | +1781% |
| Shulkers, OpenGL | 171/85 | 1119/258 | +553% |
| Placas penduradas sem texto, OpenGL | 67/32 | 1204/272 | +1686% |
| Placas com 4 linhas, só o modelo no terreno, OpenGL | 43/23 | 55/27 | +29% |
| Placas com 4 linhas, só o texto pronto (`-Pbase=textos`), OpenGL | 55/32 | 1192/298 | +2079% |
| Placas com 4 linhas, mod completo, OpenGL | 45/24 | 1192/287 | +2567% |
| Placas com 4 linhas, mod completo, Vulkan | 61/34 | 1290/374 | +2004% |
| Tudo misturado, mod completo, OpenGL | 68/38 | 1173/275 | +1618% |
| Tudo misturado, mod completo, Vulkan | 75/39 | 1271/380 | +1594% |

### Vértices das entidades
150 vacas em campo aberto (cerca de 83 na tela), 12 chunks, 30/12/2026, uma rodada de cada:

| Comparação | Sem | Com | Ganho |
|---|---|---|---|
| Só a escrita dos vértices (`-Pbase=vertices`), OpenGL | 627/158 | 698/201 | +11% |
| Só o envio mapeado (`-Pbase=envio`), OpenGL | 639/165 | 690/214 | +8% |
| Só a escrita dos vértices, Vulkan | 602/163 | 697/241 | +16% |
| Mod completo, OpenGL | 464/182 | 703/239 | +52% |
| Mod completo, Vulkan | 499/189 | 705/281 | +41% |

### Faces entre folhas
12 chunks, 30/12/2026, uma rodada de cada. Só esta otimização (`-Pbase=folhas`), salvo a última linha:

| Cena | Sem | Com | Ganho |
|---|---|---|---|
| Floresta escura (`-Pbioma=dark_forest`), OpenGL | 704/202 | 870/219 | +24% |
| Floresta escura, Vulkan | 857/325 | 973/350 | +14% |
| Selva (`-Pbioma=jungle`), OpenGL | 899/217 | 987/222 | +10% |
| Paisagem, OpenGL | 749/208 | 867/218 | +16% |
| Floresta escura, mod completo, OpenGL | 522/186 | 872/216 | +67% |

### Carregamento do terreno
Tempo do teleporte até os 533 chunks em volta estarem desenhados (`-Pload=4`, 12 chunks de distância, mundo local):

| Terreno | Sem | Com |
|---|---|---|
| Já visitado (disco) | 2,17 e 1,70 s | 1,40 e 1,32 s |
| Novo (gerado) | 35,2 e 32,0 s | 35,1 e 31,1 s |

Gerar terreno novo continua no ritmo do jogo. Em servidores, quem controla o envio é o servidor.

## Uso
- Requer Minecraft 26.1.2, Fabric Loader 0.20.1 ou mais novo, Fabric API e Java 25.
- Compilar e testar: `./gradlew build` (o jar sai em `build/libs`).
- No jogo: `/boostbench [segundos]` compara com e sem o mod.
- Desenvolvimento: `scripts/bench.sh [segundos] [mobs]` abre o jogo, mede e fecha. As opções (cena, backend, o que desligar) estão no topo do script.
- `scripts/bench.sh 3 0 -Pcenas=1` grava capturas de cenas fixas, para comparar a imagem com e sem o mod.

## CI e releases
- Todo push na `main` e todo pull request rodam `./gradlew build` no GitHub Actions.
- Para lançar uma versão, rode o workflow **Release** manualmente e informe o número (ex.: `1.2.0`). Ele compila, cria a tag `v1.2.0`
  e publica o jar no release do GitHub.
