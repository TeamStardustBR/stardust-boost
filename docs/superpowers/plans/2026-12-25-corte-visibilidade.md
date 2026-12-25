# Corte por visibilidade: campo de visão e morros

**Objetivo:** não enviar à GPU seções do mapa fora da tela ou escondidas atrás de outro terreno, com a mesma imagem.
Vale para OpenGL e Vulkan. Começa depois que o backend Vulkan estiver revisado, porque altera o `TerrainRenderer`.

## 1. Campo de visão exato
**Hoje:** `LevelRenderer.offsetFrustum` recua o frustum até conter um cubo de 8 blocos em volta da câmera, e a lista só é refeita a
cada 2° de giro. Sobram seções fora da tela em `visibleSections`.

**Mudança:** em `TerrainRenderer.collect`, testar cada seção contra o frustum deste quadro. A lista do jogo não muda, porque também
serve para compilar malhas, entidades e reordenar translúcidos.

- Usar os limites reais da malha (item 2), não o cubo de 16: modelos podem sair da seção.
- O balanço ao andar, o tremor ao levar dano e a náusea entram na projeção depois da coleta. O teste usa a mesma matriz do desenho;
  se ela não estiver disponível nesse ponto, folga angular de 1° e corte desligado durante dano ou náusea.

## 2. Atrás dos morros
Teste feito na GPU, no mesmo quadro, sem ler resultado de volta na CPU. Nada some nem aparece atrasado.

1. Um compute shader liga nos comandos indiretos só as seções visíveis no quadro anterior. Elas são desenhadas (opaco e recorte).
2. A caixa de cada seção é testada contra essa profundidade, sem escrever cor nem profundidade. O fragment shader, com
   `early_fragment_tests`, grava o número do quadro em `visivel[slot]`.
3. O compute liga as que ficaram visíveis agora e não estavam antes. Elas são desenhadas em seguida.
4. O translúcido usa a lista final.

- `slot` é `RenderSection.index`, estável enquanto a seção existe. Trocar de mundo, distância ou malha zera o slot (= não visível antes,
  então passa pelo teste).
- A caixa usa os limites reais dos vértices, calculados em `FaceGroups.sort`. Como ela contém toda a geometria, cobre todo pixel que a
  geometria cobriria: o corte não pode remover algo visível.
- Seção com a câmera dentro da caixa, ou perto o bastante para o plano próximo cortá-la, é sempre visível.
- **Requisitos:** OpenGL 4.3 (compute + SSBO) ou Vulkan com `fragmentStoresAndAtomics`. Sem isso, só o item 1.

## Como medir
- Só mundo normal: 1080p em 12 e 24 chunks, e 12 chunks com 150 mobs. Trechos "sem" desligam só o corte medido
  (`-Pbase=visao`, `-Pbase=morros`).
- Cena de montanha além da paisagem atual, e uma planície aberta, onde quase nada se esconde e o teste só custa.
- Registrar quantas seções e faces cada corte removeu.

## Pronto quando
1. A imagem é igual em pelo menos 40 vistas, parado, e em quadros durante giro e caminhada, inclusive com dano e náusea.
2. Cada corte fica apenas se render acima do ruído em mundo normal. Se perder na planície, desliga sozinho quando esconder pouco.

## Resultado
Os dois cortes ficaram. Números no README. Imagem comparada em 64 vistas em cada backend, no primeiro quadro após religar o mod: só
ruído de pixels isolados; as diferenças grandes no subsolo sumiram com a lista de seções do jogo estável.
**Não verificado:** quadros durante giro e caminhada, dano e náusea, e planície aberta.
**Validação do Vulkan:** camada 1.4.370 (core e sincronização) com o corte sempre ligado: nenhuma mensagem de erro ou aviso. Controle: sem a
barreira do início de `VulkanHills.cull`, ela acusa os conflitos de leitura e escrita esperados.
