# MultiDownloader — app Android versátil

App Android (Java) para guardar vídeos no telemóvel a partir de um link.
Motor de download: yt-dlp embutido (youtubedl-android + FFmpeg), com
navegador interno para usar a sessão do utilizador.

## O que faz

- Cola um link ou partilha um link a partir de outra app (Facebook, Instagram,
  TikTok, X, navegador, etc.) para o MultiDownloader. Ao partilhar, a app
  não abre: aparece só o diálogo Baixar vídeo / Baixar áudio e o download
  corre em segundo plano (podes partilhar vários seguidos, ficam em fila).
- Reconhece a plataforma a partir do domínio do link.
- Aceita links diretos para ficheiros `.mp4`, `.webm`, `.mov`, `.m4v` e `.3gp`.
- Em páginas públicas, procura o vídeo exposto em metadados Open Graph /
  Twitter Card, JSON-LD (`contentUrl`) e elementos `<video>`/`<source>`.
- Botão flutuante (FAB) amarelo só no navegador interno, visível apenas
  quando há um vídeo detetado na página (verificação 16x/segundo).
  No ecrã **Mais**, dentro de um site o botão da barra de endereço é
  **Fechar** (volta às plataformas, campo limpo; escrever outro
  endereço/pesquisa volta a **Ir**). Ao mudar de aba, a reprodução e o
  carregamento do site param (poupar dados móveis) e ao voltar ao Mais
  a página guardada retoma sem recarregar; a sessão fica preservada.
- Ao clicar em baixar: descobre a duração primeiro e mostra o
  diálogo compacto **Completo | Trecho**. Completo: vídeo com
  spinner com todas as qualidades possíveis para o vídeo, até Max 1080p (**720p preferido**), com triângulo visível ou
  áudio com spinner MP3/M4A (MP3 192 kbps principal), tamanhos
  apresentados conforme são descobertos, e botão **Baixar**;
  Trecho abre o diálogo de recorte. Vale para link colado, FAB do
  navegador, partilha e Repetir nos Recentes. Áudio guardado leva sempre a capa em alta
  qualidade (maxresdefault quando existe, com fallback hq/mq; maior thumbnail
  do JSON nas outras fontes), embutida inteira nas dimensões
  originais, sem recorte nem redução (JPEG original sem recomprimir;
  PNG/WebP convertidos para JPEG q95 nas mesmas dimensões), e título/artista
  embutidos no próprio ficheiro, verificados por re-leitura antes de guardar, para aparecer
  no gestor de ficheiros e no Samsung Music, não só nos Recentes; sem
  artista nos metadados, sai do título antes de « - ».
- **Baixar só um trecho** (só em vídeos com mais de 4 min; diálogo de
  opções e partilha; trecho inicial de 1:30): leitor
  de pré-visualização com linha do tempo e dois marcadores arrastáveis
  (início/fim, tempos e duração do trecho), spinner de qualidade com todas as opções possíveis até Max 1080p e triângulo visível, pré-visualizar o trecho e
  confirmar em vídeo (qualidade máxima) ou áudio MP3. No Repetir de um
  trecho, o diálogo lembra os parâmetros (início/fim, qualidade e
  formato pré-preenchidos; Trecho disponível logo). O diálogo mostra
  o tamanho do trecho («≈») conforme início/fim, qualidade e formato:
  vídeo em proporção do tamanho real do inteiro nessa qualidade, MP3
  pela duração do trecho + capa/tag; sem tamanho real da escolha fica
  «a obter tamanho…»/indisponível, nunca o tamanho do inteiro nem de
  outra qualidade. O trecho
  descarrega rápido em paralelo: lê o índice `sidx` das faixas DASH
  MP4/M4A e baixa só a fatia de bytes dos segmentos do intervalo em
  segmentos Range paralelos (como o vídeo inteiro), com corte local
  sem recodificar (MP3 convertido localmente pelo ffmpeg embutido);
  a cabeça do `sidx` cresce até 8 MB em vídeos longos (moov grande
  truncava o parse). Sem `sidx`, com falha da fatia ou do corte, a
  reserva é rápida: faixas inteiras em segmentos paralelos (o mesmo
  caminho do download inteiro) e corte local — nunca o ffmpeg numa
  só ligação; o yt-dlp `--download-sections` fica só como último
  recurso. **Trecho de live a decorrer** também: o diálogo mostra
  «Em direto há …» (tempo decorrido, a crescer) e o Trecho fica
  disponível com mais de 4 min de live; o trecho inicial são os
  últimos 1:30, terminando 30 s antes da borda do direto, e a linha
  do tempo cresce enquanto o diálogo está aberto. O download lê a
  playlist HLS (janela DVR), baixa só os segmentos do intervalo em
  paralelo e remuxa localmente sem recodificar — o ffmpeg faz seek
  mal em HLS de live do YouTube (`--download-sections` devolve o
  último minuto), por isso esse caminho fica só como último recurso;
  início anterior à janela da playlist é alcançado estendendo-a
  para trás pelo número `/sq/` dos segmentos, com seleção ancorada
  em hora real (PROGRAM-DATE-TIME); só se nem assim alcançar é que
  recusa, sem entregar outro intervalo como se fosse o pedido. Era a ligação única do ffmpeg nesse
  caminho que ficava presa a 0,06–0,19 MB/s, pior nos trechos porque
  saltavam o nativo segmentado. Entra na
  mesma fila/Recentes (detalhe «trecho 0-10–0-25», sem tamanho do vídeo
  inteiro; só o MP3 mostra tamanho pela duração do trecho) e o ficheiro
  final leva «(trecho 0-10-0-25)» no nome. A timeline abre já com a duração conhecida do diálogo (0:00–1:30) mesmo sem pré-visualização; a pré-visualização usa ExoPlayer/Media3 mal o stream chega (HLS de live incluido, com os cabecalhos do formato; na live a posicao/seek sao mapeados da janela HLS para o relogio desde o inicio da live pela hora real), com a pagina movel do YouTube, o incorporado oficial e o stream no MediaPlayer como reservas por esta ordem. Progresso do trecho pelo crescimento real do ficheiro, no formato «d_size/f_size · velocidade · faltam ~ETA» (f_size esperado proporcional). No diálogo, a duração é obtida primeiro em corrida paralela de fontes leves (opção de trecho logo) e os tamanhos chegam um a um, em paralelo, conforme são descobertos.
- O diálogo de download e o ecrã **Recentes** mostram o **espaço livre
  do armazenamento interno** («Espaço livre no armazenamento interno:
  45,67 GB», base decimal com duas casas como os tamanhos); no diálogo,
  se o tamanho conhecido da escolha não couber, o aviso fica a vermelho
  com «insuficiente para esta escolha» (não bloqueia o download).
- Ecrã **Recentes** com estado e barra de progresso ao vivo de cada download,
  além da notificação de progresso. Tocar num item concluído reproduz no
  **leitor interno** (o mesmo leitor avançado do Cofre — play/pause, seek,
  velocidade, gestos de brilho/volume, duplo toque ±10s, repetir,
  anterior/seguinte pelos concluídos presentes — mas sem PIN nem
  `FLAG_SECURE`: captura permitida como fora do Cofre; áudio abre com a
  capa e os mesmos controlos). Não abre app exterior para reproduzir;
  partilhar continua pelo diálogo do sistema.
- Guarda na raiz do armazenamento interno:
  **/storage/emulated/0/MultiDownloader/vídeo**,
  **/storage/emulated/0/MultiDownloader/audio** (com a letra `.lrc` ao lado) e
  **/storage/emulated/0/MultiDownloader/status** (estados do WhatsApp), com
  escrita direta (permissão de todo o armazenamento) e MediaScanner para
  aparecer na galeria.
- **Cofre** (no ecrã Mais): vídeos e imagens privados encriptados AES-GCM com chave
  derivada do PIN (PBKDF2-HMAC-SHA256, 300 mil iterações; cofres antigos migram no primeiro PIN certo), em `/storage/emulated/0/MultiDownloader/.private` (pasta oculta com `.nomedia`, fora dos dados internos; sem migração). Pastas de trabalho/parciais de downloads, capas dos Recentes e temporários também vivem em `.private/downloads`, `.private/thumbs` e `.private/temp`, limpos no fim de cada download; dentro da app ficam só o motor yt-dlp/FFmpeg extraído pela biblioteca, WebView/sessão e preferências. PIN definido na
  primeira abertura; PIN esquecido = sem recuperação. Junto aos encriptados fica
  `vault.key` (sem `.bak` permanente; escrita atómica tmp+fsync+rename) só com
  salt/iterações/verificador HMAC e o estado do bloqueio escalonado autenticado
  por MAC — nunca PIN nem chave em claro — por isso limpar dados ou
  desinstalar/reinstalar recupera o Cofre com o PIN existente em vez de criar
  outro (a pasta MultiDownloader tem de ficar). Menu de opções (⋮) do Cofre
  aberto com **Alterar PIN** (diálogo PIN atual / PIN novo / confirmar PIN
  novo, mínimo 6 dígitos no novo e com o bloqueio escalonado no atual):
  ficheiros, capas e índice são re-encriptados com a chave nova e, se a
  alteração for interrompida, abrir com o PIN novo conclui-a (o PIN antigo
  já não abre a meio). Abas Vídeos | Imagens, botão Adicionar em baixo;
  ao sair da app o ecrã fica preto e no regresso pede o PIN. Leitor interno
  avançado estilo Samsung (vídeo: play/pause, seek com tempos, ±10s,
  velocidade 0,5–2x, ecrã inteiro/rotação, brilho/volume por gestos, duplo
  toque, bloquear controlos, repetir, anterior/seguinte; imagens: zoom/pinch
  e deslizar entre imagens, sem partilha); voltar do leitor vai à lista sem
  trancar e o desencriptado só vive na cache interna, apagado ao sair.
  Só a sessão/cookies, a cache da extração e o temporário
  desencriptado ao tocar ficam na cache interna da app
  (apagados no fim), nunca em texto simples na pasta
  partilhada.

## Limites importantes

A app destina-se a vídeos que tens direito de guardar. Não contorna
privacidade nem DRM. O navegador interno usa a tua própria sessão, iniciada
por ti dentro da app, e só deteta os ficheiros de vídeo que a página carrega
para reproduzir; conteúdo protegido por DRM não é descarregável por esta via.
Para vídeos teus, usa a opção de download/exportação da própria plataforma
quando ela existir.

## Compilar

Requisitos: JDK 17 ou 21 e Android SDK com plataforma API 36.
Arquitetura suportada: **só 64 bits (arm64-v8a)**
(`abiFilters 'arm64-v8a'`), com o motor yt-dlp/FFmpeg dessa arquitetura.
Capturas de ecrã: permitidas em toda a app **exceto** dentro do Cofre
e nos diálogos de PIN (`FLAG_SECURE` só aí). A primeira tela do Mais
negava captura em alguns telemóveis (Galaxy A26) porque o campo de
endereço era `textVisiblePassword` — o sistema tratava-o como
informação sensível no ecrã; agora a vista é `textUri` e a variação
visible-password vai só no EditorInfo do IME
(`PrivateAddressEditText`), mantendo o teclado sem sugestões nem
aprendizagem. WebView e SurfaceView do leitor nascem `gone` no XML.

```bash
./gradlew app:assembleDebug
```

APK gerado em:

```text
app/build/outputs/apk/debug/app-debug.apk
```

- `applicationId`: `com.sergio.multidownload`
- `minSdk`: 33 · `targetSdk`/`compileSdk`: 36
- Versão: 1.0.60 (versionCode 224)
- LiveClip do Facebook falhava com «Requested format
  is not available», corrigido na mesma versao
  (ajuste, tema intacto). Problema detalhado: os
  metadados adiados extraem em paralelo com a reserva
  e escreviam por cima da extraccao do dialogo mesmo
  quando a nova vinha sem formatos ou sem os
  format_ids exactos escolhidos; a reserva carregava
  essa info com o selector do dialogo e o yt-dlp
  recusava, e a cadeia de retries repetia os mesmos
  ids mortos (depois o generico restrito mp4/m4a, que
  os formatos DASH da live nem sempre satisfazem, e
  o anonimo sem formatos) ate ao Falhou. Solucao:
  extraccao de metadados pior que a do dialogo (sem
  formatos/ids) ja nao a substitui neste caso; o erro
  passa a ser classificado e a reserva larga os ids,
  escolhendo por qualidade ate a altura escolhida sem
  exigir ext/codec (hd/sd so dentro do nominal), na
  mesma info e, se ela nao tiver formatos, em
  extraccao fresca com a sessao; o selector de
  qualidade fica no job e nos retries seguintes, sem
  voltar aos ids mortos.
- LiveClip do Facebook continuava igual no
  «A preparar», corrigido na mesma versao (ajuste,
  tema intacto). Problema detalhado, provado no
  codigo: o dialogo sabia que era live e tinha a
  duracao da linha do tempo, mas a confirmacao so
  passava inicio/fim; o servico tentava redescobrir
  live/decorrido em caches que, no Facebook sem
  inicio/duration, podiam vir vazios, e um
  cachedDuration a zero ainda apagava a duracao do
  intent. Sem esse sinal, nao marcava
  facebookLiveClip, nao adiava metadados e a via
  directa nem era elegivel -- a fase nova nem
  aparecia e a demora ficava igual. Solucao: a
  confirmacao passa live + duracao da timeline pelo
  DownloadOptionsDialog/DownloadStarter (extra
  live_clip, known_duration pelo maior valor), a
  fonte fixa de pre-visualizacao tambem prova live,
  o servico usa esse sinal para fase/metadados
  adiados e o motor para a via directa, sem apagar
  duracao conhecida com zero.
- LiveClip do Facebook: o «A preparar» passa a dizer
  a fase, corrigido na mesma versao (ajuste, tema
  intacto). Problema detalhado: o estado generico
  escondia esperas muito diferentes antes do primeiro
  byte -- abrir pelo dialogo, manifesto guardado,
  segmentos/fragments do dialogo, GET sequencial a
  candidatos do manifesto (com repeticao sem sessao),
  escolha de segmentos, espera por licenca de ligacao,
  ligacao/repeticao aos segmentos e, se a via directa
  nao servisse, espera/atualizacao dos dados e reserva;
  nao se sabia do que estava a preparar. Solucao, so
  neste caso: estado curto «A preparar: <fase>» nos
  Recentes/notificacao, segundos nessa fase a partir
  dos 3 s, transicoes no log («preparar:<fase>» com
  tempo desde o arranque) e «A preparar» generico de
  callbacks/reserva ja nao apaga a fase conhecida.
  Depois do primeiro byte manda o progresso normal;
  outros downloads mantem o texto de sempre.
- Cliplive do Facebook demorava no «A preparar»,
  corrigido na mesma versao (ajuste, tema intacto),
  com base nos cinco ficheiros do Sergio. Problema
  detalhado, provado no codigo: a via directa ja
  existia (snapshot/fragments do dialogo, metadados
  adiados), mas antes do primeiro byte ainda havia
  (1) GET fresco ao manifesto, sequencial por
  candidato (8 s ligar + 15 s ler, sessao+anonimo a
  dobrar), com os fragments ja na mao e o XML ja
  buscado minutos antes para a pre-visualizacao
  fixa deitado fora -- no prototipo dele o
  DownloadService lia o live.mpd guardado ja no
  onStartCommand, zero rede antes dos segmentos;
  (2) ensureInit do yt-dlp/FFmpeg e reler a sessao
  no motor antes da via directa; (3) fetchSizes novo
  lancado no enqueue so para o esperado do progresso
  do trecho, a competir com o arranque. Solucao:
  LiveStreamCache guarda o XML do manifesto buscado
  na pre-visualizacao (rememberManifest, tecto 4 MB,
  sem cookie) e o download parseia-o sem GET;
  ordem da via DASH por primeiro byte -- manifesto
  guardado, fragments do JSON (zero rede, janela/
  qualidade validadas), so entao GET fresco aos
  candidatos (que tambem fica guardado); init corre
  em fundo em paralelo com os segmentos e so se
  espera por ele no remux/reserva, reler cookies
  fica para a reserva que extrai; sem fetchSizes
  novo para trecho de live (esperado vem das
  partes/bandwidth, LiveProgress). Log de fase novo
  «directo-inicio» ao lado de «primeiro-byte» para o
  proximo diagnostico medir o arranque.
- Crash do dialogo de pre-visualizacao/timeline do
  trecho (Facebook, e YouTube as vezes): parava uns
  5 s e depois a app fechava, corrigido na mesma
  versao (ajuste, tema intacto). Problema detalhado,
  provado no codigo: setHintStatus() chamava-se a si
  proprio sem condicao de paragem no ramo normal
  (live sem fonte fixa atrasada mais de 60 s, ou
  video normal) -- recursao infinita na thread da UI
  mal a pre-visualizacao entregava o stream/ficava
  pronta (applyPreview/onReady), a encher a pilha ate
  StackOverflowError: dialogo congelado e processo
  morto. So escapava quando a fonte fixa comecava
  mais de 60 s depois do inicio da live («disponivel
  desde»), dai ser intermitente e igual nas duas
  plataformas -- nao era o download nem a timeline.
  Solucao: o ramo normal mostra a dica
  (statusView.setText(hintRes())); auditoria de
  auto-chamadas nos ficheiros de clip sem outra
  recursao sem paragem.
- App fechava a processar trecho de live (Facebook, e
  YouTube as vezes), corrigido na mesma versao (ajuste,
  tema intacto). Problema detalhado, provado no codigo:
  memoria sem tecto util nas vias novas -- parse do MPD
  construia a lista inteira de segmentos por cada
  representacao "melhor" e deitava a anterior fora;
  r=-1/duration expandiam ate 200 mil segmentos/faixa e
  o extendBack ate 50 mil, com URLs longas; a fonte fixa
  da pre-visualizacao estendia ate ao inicio da live sem
  limite e gerava o MPD/playlist estatico como String
  gigante (+copia toString + copia getBytes); o trim era
  remove(0) em ciclo, O(n^2); e OutOfMemoryError nao era
  apanhado em nenhuma via (so Exception), por isso a app
  fechava em vez de cair para a reserva. Solucao:
  representacoes escolhidas antes de construir segmentos
  (so as 2 faixas usadas); tecto de 30 mil segmentos/
  faixa no parse/extendBack/fetch HLS; historico da
  fonte fixa limitado a 12 mil segmentos/faixa
  («disponivel desde» mais tarde em lives muito longas);
  MPD/playlist escritos em streaming para o ficheiro;
  trim por indice+subList; guarda de segmentos pedidos
  compativeis com a duracao do trecho (DASH e HLS);
  manifesto lido ate 12 MB; e Throwable apanhado na
  fonte fixa, no fetcher da pre-visualizacao e nas vias
  directa/rapida do motor -- falha cai para a reserva,
  nunca fecha a app.
- Funcionamento ajustado pela ideia dos cinco ficheiros
  do Sergio (MainActivity/ClipDialog/DownloadService/
  HlsPlaylist/DashManifest do TrechoLive), mesma versao
  (ajuste) e tema intacto. Problema detalhado: download,
  controlos compactos, loop, extendBack, snapshot e
  percentagem por partes ja estavam integrados, mas a
  pre-visualizacao continuava no stream dinamico, so com
  a janela recente da live -- Ver inicio/arrastar para
  tras num trecho antigo caia fora da janela DVR e nao
  mostrava o fotograma, embora o download soubesse ir
  buscar esses segmentos. Solucao: novo arquivo separado
  download/clip/LivePreviewSource.java constroi, a partir
  da info ja extraida pelo dialogo, a fonte fixa do
  prototipo -- HLS muxado ate 720p estendido por /sq/N/
  e escrito como playlist fixa ENDLIST com hora real;
  Facebook experimenta todos os manifestos candidatos
  ate um dar mesmo MPD, estende FBPredictedMedia/template
  e escreve MPD estatico SegmentList; pesquisa binaria
  pelo segmento mais antigo ainda disponivel (so 404/410
  cortam) e trim da linha do tempo, com «disponivel
  desde» no estado quando o DVR comeca depois do inicio.
  O desvio de origem viaja no ClipPreviewCallback ate ao
  ClipExoPreview (posicao/seek no relogio do dialogo);
  stream dinamico fica de reserva, cookie so no manifesto
  facebook.com, nunca em segmentos/fbcdn/YouTube, e
  falha a construir nao muda o comportamento anterior.
  Nao importado: PlayerView/RangeSlider/tema do prototipo,
  servico standalone, Filmes/TrechoLive e autoplay --
  mandam o tema, a fila unica, uma so pasta/notificacao,
  foco de audio e economia de dados da app.
- DashManifest/DashManifestClipDownloader substituidos
  pelos ficheiros do Sergio (problema do cliplive do
  Facebook corrigido e confirmado por ele), mesma
  versao/tema: FBPredictedMedia/FBStartPts/oldestNumber,
  hora exacta server-lastFrame, "&" soltos no XML,
  varios manifestos candidatos e cookie com reserva
  anonima. Correccoes provadas repostas sobre a base
  dele: ancora liveStart sem availabilityStartTime,
  Period@start, altura sem height, r=-1 expandido,
  fragments do JSON sem manifesto, porta global de
  ligacoes, UA facebookexternalhit e duracao final
  verificada.
- Cliplives do Facebook presos em «A preparar» (dois
  em simultaneo), resolvido na mesma versao (ajuste,
  tema intacto, prioridade ao primeiro byte).
  Problema detalhado, provado no codigo: (1) a chave
  canonica so existia para o YouTube; no Facebook era
  o URL cru, e o mesmo video chega com m./www./web.,
  watch/?v=, /videos/ e parametros de partilha -- o
  snapshot do dialogo ficava numa chave e o download
  procurava noutra, via directa nem arrancava.
  (2) Sem duration/inicio do Facebook, a janela de
  fragments ancorava no fim do trecho e o inicio
  ficava fora dela: via recusada antes do 1o byte.
  (3) A via DASH ignorava a porta global: dois clips
  eram 24 ligacoes fora de orcamento. (4) Na reserva,
  o motor desistia dos metadados aos 8 s e lancava
  outra extraccao por cima da que ja corria (x2
  clips). Solucao, baseada no codigo dele (snapshot
  lido ja no arranque, seleccao em hora real, pool
  de 6): chave fb:<id> canonica; startClip passa o
  decorrido do dialogo e a janela ancora nele menos
  a idade do snapshot; segmentos DASH pela porta
  global (20/12 FIFO); espera pelos metadados em
  curso sem extraccao duplicada; logs da janela e
  da via nao entrada.
- Notificacao de download concluido abre o ficheiro
  no leitor interno (funcionalidade nova, tema
  intacto). Problema detalhado: a notificacao
  terminal («Video/Audio guardado») usava o mesmo
  PendingIntent generico dos Recentes (pedido 42, so
  open_recents), por isso clicar abria a lista e nao
  o ficheiro -- e os extras nem contam para a
  igualdade de Intent, logo concluidos diferentes
  partilhavam o mesmo intent. Solucao:
  DownloadNotifications.completedIntent(downloadId)
  com pedido e data unicos por download e extra
  open_download_id, so no Guardado (Falhou continua
  nos Recentes, Repetir no menu); MainActivity
  consome o extra em onCreate/onNewIntent, fecha
  navegador/Musica/Estados/Cofre (tranca) e chama
  RecentsController.openCompleted, que mostra os
  Recentes e reproduz o item no leitor interno como
  tocar no cartao (anterior/seguinte pelos concluidos,
  voltar fecha para a lista, audio com capa).
  Registo sumido/ficheiro eliminado: fica a lista com
  o aviso de ficheiro em falta, sem leitor vazio.
- Cliplive do Facebook sem arrancar, resolvido na
  mesma versao (ajuste, tema intacto). Problema
  detalhado: o Facebook nao entrega manifest_url nem
  HLS, entrega formatos DASH com fragments no JSON --
  e o LiveStreamCache so guardava manifesto/variantes
  HLS. A entrada nascia vazia, freshFor devolvia null
  e a via directa nem arrancava para o Facebook:
  caia na espera por metadados/re-extraccao, preso em
  «A preparar». Solucao, baseada no codigo dele (o
  live.mpd guardado que o DownloadService lia ja no
  onStartCommand): LiveStreamCache guarda o snapshot
  da info do dialogo com o decorrido no instante da
  captura; fora do YouTube a via directa comeca pelos
  fragments desse snapshot, zero extraccao/rede antes
  dos segmentos; a janela de fragments ancora na
  captura, nao no instante do download. Metadados
  continuam adiados para depois do primeiro byte.
- Trechos de live: prioridade e iniciar o download,
  metadados em paralelo depois do primeiro byte,
  resolvido na mesma versao (ajuste, tema intacto).
  Problema detalhado: Facebook Live preso em
  «A preparar». (1) LiveInfo.remember apagava a chave
  quando a extraccao nao trazia inicio da live
  (Facebook: is_live sem release_timestamp/timestamp
  e duration vazia), logo isLive(url) era false e a
  via directa pelo stream do dialogo nem arrancava.
  (2) A thread de metadados nascia ao enfileirar e
  extraia/sondava/baixava capa a competir com o
  arranque dos segmentos. Solucao: chaves em direto
  guardadas mesmo sem inicio conhecido; via directa
  tambem quando ha stream fresco no LiveStreamCache;
  metadados do trecho de live adiados
  (DownloadJob.metadataStarter) e arrancados pelo
  motor no primeiro byte, em paralelo -- ou logo se
  a via directa falhar e a reserva precisar da
  extraccao. Metadados tardios nao reescrevem o
  detalhe final nem o total esperado da live.
- Foco de audio no dialogo de pre-visualizacao +
  cliplive do Facebook, resolvidos na mesma versao
  (ajuste, tema intacto). Problema detalhado:
  (1) nenhum leitor da pre-visualizacao (ExoPlayer,
  pagina movel/incorporado, MediaPlayer) pedia audio
  focus: tocava por cima de outra app e de chamadas.
  Solucao: novo ui/clip/ClipAudioFocus, pedido
  transitorio mal o dialogo abre (outra app pausa e
  retoma ao fechar), ganho adiado durante chamada,
  perda transitoria pausa e retoma no fim, perda
  definitiva pausa sem retomar, duck baixa volume
  nos tres leitores + MediaPlayer; play so com foco,
  intencao separada de estar a tocar, abandono ao
  fechar depois de parar os leitores.
  (2) Facebook cliplive continuava mal: r="-1" da
  SegmentTimeline contava como um segmento (validacao
  do fim falhava -> reserva lenta), MPD sem
  availabilityStartTime ou sem fuso matava a seleccao
  por epoch, representacao sem height escolhia o
  maior bitrate ignorando a qualidade, sem
  manifest_url (XML embebido) a via nem arrancava
  apesar dos fragments ja no JSON, faixas iam
  sequenciais, erro fatal nao abortava as outras
  ligacoes, UA de browser rate-limited no Facebook e
  duracao final nunca verificada. Solucao: r=-1
  expandido ate a borda/fim, ancora no inicio da live
  + Period@start + datas robustas, altura por
  maxHeight/id/largura, via fragments do JSON como
  reserva do manifesto, faixas em paralelo 6+6 com
  aborto comum, facebookexternalhit nos hosts do
  Facebook, manifesto fresco uma vez apos 4xx e
  verificacao da duracao do ficheiro final.
- Liveclip do Facebook arrancava a 0,13 MB/s, resolvido
  na mesma versao (ajuste, tema intacto), aplicando a
  resolucao do codigo-solucao dele. Problema detalhado:
  captura dele -- Facebook Live a descarregar a
  0,13 MB/s (velocidade de reproducao) com carregados/
  final no detalhe, assinatura da reserva
  --download-sections do ffmpeg numa so ligacao
  (--concurrent-fragments 1), nao da via do manifesto
  (percentagem por partes, sem /final). A via do
  manifesto recusava o trecho quando o inicio era
  anterior a janela da SegmentTimeline («fora da
  janela»): a timeline de uma live so lista os ultimos
  segmentos. Agravante no caminho quente: cada leitura
  somava o array de todas as partes. Solucao detalhada:
  a ideia central do HlsPlaylist dele (extendBack)
  aplicada ao DASH -- DashManifest guarda o template
  $Number$/$Time$ do primeiro segmento e sintetiza os
  anteriores decrementando numero/tempo ate ao inicio
  pedido (tectos de sanidade; fora do DVR o GET falha
  e a reserva trata, nunca outro intervalo); fetch
  como o DownloadService dele -- pool fixo de 6, todas
  as tarefas submetidas, segmentos inteiros, 4
  tentativas, contador Atomico simples, buffer 64 KB,
  juntos pela ordem, faixa a faixa.
- Liveclip do Facebook nao arrancava + tamanho do trecho
  a variar, resolvidos na mesma versao (ajuste, tema
  intacto). Problema detalhado: (1) capturas dele --
  Facebook Live preso em «a preparar» sem primeiro byte
  e o final do trecho do YouTube a variar (339,57 ->
  338,68 MB). O «final» era o total esperado refinado
  pela media dos segmentos feitos: numero que se corrige
  a cada segmento nao se mostra. (2) A via do manifesto
  pedia o MPD do Facebook SEM o cookie da sessao (a
  extraccao do dialogo usou-a): recusa/redirect para
  login, parse morto antes do primeiro byte, reserva
  lenta em «a preparar». Agravantes provados no codigo:
  manifesto SegmentTemplate@duration sem SegmentTimeline
  (o outro modo live do DASH) era recusado; template no
  Period e contentType nao eram lidos; HTTP 4xx num
  segmento repetia 4 tentativas x centenas de segmentos
  sem primeiro byte; contador de bytes com tecto fixo
  de 4096 partes subcontava trechos longos. Solucao
  detalhada: percentagem mostrada = partes feitas
  ponderadas por faixa (a formula do codigo dele,
  exacta e monotonica, job.livePercent), detalhe com
  carregados reais sem /final + velocidade + faltam
  ~ETA do esperado interno; cookie da sessao so para
  host facebook.com no manifesto (filtrado por pedido,
  nunca para fbcdn/YouTube anonimo), MPD validado com
  log do HTTP; DashManifest aceita duration sem timeline
  (segmentos do startNumber ate a borda), template
  herdado do Period e contentType; 4xx (exceto 408/429)
  falha ja sem repetir; capacidade de partes pelo
  numero real de segmentos.
- Percentagem do trecho de live no nosso jeito + liveclip
  do Facebook preso em «a preparar», resolvidos na mesma
  versao (ajuste, tema intacto). Problema detalhado:
  (1) no codigo dele o progresso e so a percentagem de
  partes feitas ((i+1)*100/parts), mas aqui a live nao
  tinha percentagem nenhuma -- sem tamanho final exacto
  nao havia total para a formula parcial/total x 100, e
  a linha ficava so «bytes · velocidade», sem % nem ETA
  (em MP3 ainda pior: o total era o tamanho final do
  MP3 e os bytes carregados os da fonte muxada);
  (2) o Facebook nao tem HLS, vai pela via do manifesto
  DASH, e essa via nunca publicava progresso entre o
  «A preparar» e o «A converter» -- os segmentos
  descarregavam mas o estado ficava preso em
  «a preparar» o trecho inteiro. Solucao detalhada:
  novo download/clip/LiveProgress converte segmentos/
  fragmentos (a fonte da percentagem dele) em total
  esperado por faixa -- semeado pela taxa declarada x
  duracao (manifesto/sq) ou pelos tamanhos sondados
  (Range, exacto quando todos sondados), refinado pela
  media real dos segmentos feitos ate convergir no
  exacto -- e publica-o como clipExpectedBytes com a
  marca liveExpectedEstimate; a formula central mostra
  entao «A descarregar... X%» + carregados/final +
  velocidade/faltam ~ETA, tudo da mesma conta, nas tres
  vias (HLS inteiro/Range, manifesto, DASH sq) e tambem
  em MP3. A via do manifesto ganhou ticker de progresso
  de 500 ms como as outras, so depois do primeiro byte
  e nunca por cima do Pausado: o liveclip do Facebook
  passa a «A descarregar... X%» mal os segmentos
  comecam. Falha de via limpa a estimativa dela antes
  da reserva.
- «A preparar» longo no trecho de live resolvido na
  mesma versao (ajuste, tema intacto), baseado na
  solucao dele: a velocidade ja nao estava presa, mas o
  arranque levava muito tempo. Problema detalhado: no
  prototipo dele o ClipDialog ja tinha URL+cabecalhos da
  playlist HLS (ou o manifesto DASH guardado) e passava-os
  ao DownloadService, que pedia segmentos logo -- primeiro
  byte imediato, sem yt-dlp. Aqui o dialogo/pre-visualizacao
  ja extraia o mesmo, mas o download deitava-o fora:
  espera pelos metadados ate 8 s no trecho, re-extraccao
  fresca se a info faltasse/expirasse, e no torneio de vias
  o DASH sq= ia primeiro e, sem faixas adaptativas na info
  do dialogo, extraia duas vezes (visionos anonimo +
  --live-from-start, watchdog de 30 s) antes de tentar
  manifesto/HLS dessa mesma info; so depois vinham ate
  quatro extraccoes frescas HLS em serie. Solucao
  detalhada: (1) novo download/clip/LiveStreamCache guarda
  por link o manifesto e as variantes HLS (altura/URL/
  cabecalhos, sem Cookie) de cada extraccao de live do
  dialogo/pre-visualizacao/metadados, frescos 15 min;
  (2) o motor tenta a via directa ANTES da espera pelos
  metadados -- manifesto primeiro (todas as qualidades,
  parse escolhe ate maxHeight, faixa de audio pura),
  senao a variante HLS da qualidade escolhida, recusando
  entregar abaixo dela existindo maior na live; segmentos
  logo pelo metodo dele (inteiros, 6 em paralelo, detector
  de ritmo para Range), sem extraccao nenhuma antes do
  primeiro byte, log «trecho live directo»; (3) torneio
  reordenado: nenhuma extraccao fresca antes das vias ja
  na mao -- sq= so primeiro se as faixas ja vierem na
  info, senao manifesto/HLS da info, e as extraccoes
  frescas (sq= e clientes HLS) so como reserva. Falha da
  via directa cai para o caminho normal intacto; pausa/
  cancelar/fila/uma notificacao iguais.
- Ideia completa do Sergio aplicada (novo, sobe versao;
  tema/estilo/cores intactos, so funcoes): ele mandou
  ClipDialog/DashManifest/DownloadService/HlsPlaylist do
  prototipo TrechoLive e mandou aplicar download,
  pre-visualizacao e controlos compactos sem mudar o
  tema. Problema detalhado: os controlos do prototipo
  (Inicio/Fim +-5s/1min/10min, Ver inicio/fim, loop da
  seleccao) nao existiam -- so arrastar marcadores, sem
  ajuste fino numa live de horas; a pre-visualizacao
  recusava manifesto DASH (.mpd fora dos candidatos,
  ExoPlayer sem DashMediaSource); e o download nao tinha
  a via do manifesto (SegmentTemplate+SegmentTimeline),
  so DASH sq= do YouTube e HLS. Solucao detalhada:
  (1) Controlos compactos no dialogo, nos fundos/cores
  que ja existem (bg_input/bg_button_primary,
  text_primary/on_primary, nenhum layout de tema
  tocado): passo 5s/1min/10min + Inicio-/Inicio+/Fim-/
  Fim+ numa linha cada, Ver inicio/Pre-visualizar/Ver
  fim na mesma linha (fim = ultimos 5 s), minimo 1 s,
  fotograma do marcador mexido, e loop da seleccao na
  pre-visualizacao (volta ao inicio no fim ate pausar,
  ExoPlayer/web e MediaPlayer). (2) Pre-visualizacao
  DASH: dependencia media3-exoplayer-dash 1.8.0,
  DashMediaSource para .mpd no ClipExoPreview, e
  manifest_url/.mpd dos formatos como candidato no
  ClipPreviewFetcher quando nao ha HLS/progressivo
  fiavel (HLS provado nao se troca as cegas), com os
  cabecalhos do formato. (3) Download por manifesto:
  novos download/clip/DashManifest (parse do prototipo,
  seleccao em hora real, parser endurecido contra XXE)
  e DashManifestClipDownloader (init+segmentos inteiros
  6 em paralelo, 4 tentativas, junta por faixa, remux
  -copyts; streaming para ficheiro, progresso sem
  dobrar no retry, pausa sem gastar tentativa,
  cancelar, uma notificacao, destino MultiDownloader)
  como reserva entre o DASH sq= e o HLS intactos -- sem
  manifesto devolve logo false. Nao importado: PlayerView/
  Material/RangeSlider e servico standalone/Filmes/
  TrechoLive (tema, fila unica e uma pasta mandam).
  Build manual: jar media3-exoplayer-dash em
  deps/media3 (o script apanha *.jar).
- ExoPlayer/Media3 na pre-visualizacao do trecho (novo,
  sobe versao; tema/aspecto intactos, so funcoes -- o
  Sergio mandou «Vamos sim usar exoplayer» depois de a
  integracao anterior o ter deixado de fora). Problema
  detalhado: a pre-visualizacao dependia da pagina movel
  do YouTube (pesada em dados, autoplay/ads, seek por JS)
  e do MediaPlayer como reserva de stream, enquanto o
  prototipo TrechoLive dele ja provava o desenho certo
  (ExoPlayer HLS + seleccao em hora real); o risco
  apontado antes era a dependencia partir o build manual
  e o Android Code Studio e o PlayerView/Material
  mudarem o tema. Solucao detalhada: dependencias
  androidx.media3:media3-exoplayer +
  media3-exoplayer-hls 1.8.0 (google() ja estava nos
  repositorios), SEM media3-ui e SEM Material/RangeSlider
  -- novo ui/clip/ClipExoPreview desenha na SurfaceView
  que ja existe no dialogo, linha do tempo/marcadores/
  qualidades/MP3/tamanho/Repetir iguais, nenhum layout
  tocado. ExoPlayer e o leitor primario mal o fetcher
  entrega o stream (HLS via HlsMediaSource, progressivo
  via ProgressiveMediaSource, cabecalhos do formato com
  UA proprio e sem Cookie); cadeia de reservas: stream
  de reserva no ExoPlayer -> pagina movel -> incorporado
  -> stream no MediaPlayer; sem stream nenhum, pagina
  movel como antes. Live: posicao do ExoPlayer e relativa
  a janela DVR, a linha do tempo conta desde o inicio da
  live -- desvio calculado da hora real do inicio da
  janela (windowStartTimeMs/PROGRAM-DATE-TIME) menos o
  inicio da live (LiveInfo), com estimativa decorrido-
  janela sem essa data; duracao da janela nunca encolhe
  a linha do tempo. Timeout de pronto 15 s como as
  reservas web. Build manual: jars Media3 + transitivas
  (guava e anotacoes/collection/exifinterface) em
  hidden_files/manual-build/deps/media3, strings
  exo_download_* do AAR fundidas nos recursos e R de
  androidx.media3.exoplayer gerado (--extra-packages),
  como no Gradle; androidx.core fica de fora do dex
  manual (so o DownloadNotificationHelper, nao usado,
  o referencia; d8 limpo sem ele). Leitor interno dos
  Recentes/Cofre continua o VideoEngine proprio (gestos/
  velocidade/brilho/cortina provados) -- ExoPlayer entra
  onde o prototipo o usava, na pre-visualizacao.
  Verificado: aapt2 compile+link e javac de todo o
  codigo duas vezes (155 fontes, 315 classes, R da app +
  R do exoplayer) e d8 para /tmp limpo (classes.dex +
  classes2.dex ~11 MB no total com yt-dlp; APK cresce
  alguns MB com o Media3). Nao testado em telemovel.
- Trecho de live, solucao/ideia do Sergio integrada
  (mesma 1.0.57, ajuste; tema/aspecto da app intactos,
  so funcoes): ele mandou ClipDialog/DownloadService/
  HlsPlaylist de um prototipo TrechoLive. Problema que
  a ideia resolve e que faltava aqui: a media playlist
  HLS so traz os ultimos segmentos e um trecho com
  inicio anterior a janela era recusado («fora da
  janela DVR») e caia para o --download-sections
  (intervalo errado, uma ligacao). Solucao integrada
  no motor existente: (1) HlsPlaylist.extendBack --
  segmentos anteriores pedidos decrementando o numero
  /sq/N/ do URL, com tempos sintetizados pela duracao
  media e tecto de sanidade; a recusa so acontece se
  mesmo estendida a janela nao alcancar o inicio.
  (2) PROGRAM-DATE-TIME propagado segmento a segmento
  (antes so o segmento com a etiqueta levava data) e
  seleccao ancorada em hora real (epoch) quando ha
  data + inicio da live, como no prototipo, em vez de
  depender so do offset da janela. (3) Download HLS
  pelo metodo dele primeiro: segmento inteiro, 6 em
  paralelo, sem Range nem sondagem HEAD, primeiro byte
  imediato, 4 tentativas por segmento -- adaptado a
  fila/Recentes (streaming para ficheiro em vez de
  byte[] em memoria, progresso pelos bytes reais sem
  contar a dobrar no retry, pausa sem segurar ligacao
  nem gastar tentativa, cancelar, uma so notificacao,
  destino MultiDownloader em vez de Filmes/TrechoLive).
  Detector de ritmo (10 s activos abaixo de 200 KB/s
  com segmentos por fazer, pausa fora da conta) corta
  para a via Range 256 KB/12 ligacoes intacta, porque
  segmento inteiro ja mediu 0,06 MB/s nesta app e a
  melhor base medida (pico 1,88/media 1,04) nao se
  deita fora sem prova nova. Nao importado, com razao:
  ExoPlayer/Media3 + RangeSlider do ClipDialog (nova
  dependencia pesada, partia o build manual/Android
  Code Studio e substituia o dialogo provado com
  timeline/marcadores/qualidades/MP3/tamanho/Repetir;
  tema mantem-se), servico standalone e publicacao em
  Filmes/TrechoLive (violava fila unica, uma pasta e
  uma notificacao). Verificado: aapt2 compile+link e
  javac de todo o codigo duas vezes (155 fontes, 303
  classes) e teste JVM do extendBack (sq 100->94,
  tempos absolutos certos, sem /sq/ nao estende).
  Nao testado em telemovel.
- Trecho de live, pesquisa profunda web/documentos
  (mesma 1.0.57, ajuste): nao ha prova de HLS DVR
  intrinsecamente ritmado ao bitrate -- ha
  contra-evidencia de trechos passados a 20-30x tempo
  real. Provado: limite por ligacao/pedido no
  googlevideo, cliente sequencial (yt-dlp delega HLS
  live para ffmpeg), throttle soft de ~50-70 KB/s com
  desafio n por resolver (assinatura dos 0,06 MB/s),
  PO token nao exigido em HLS, e cookies autenticados
  a fazer desaparecer manifestos live (yt-dlp #15274,
  PR #16771) -- a reserva era web_safari COM cookies.
  A via com mais prova de catch-up rapido e a do
  yt-dlp --live-from-start/ytarchive: DASH adaptativo
  sq=. Solucao: novo LiveDashClipDownloader (arquivo
  separado) -- faixas avc1 ate maxHeight + mp4a da info
  visionos anonima ou extraccao fresca anonima
  (visionos, depois --live-from-start), cabeca em
  X-Head-Seqnum/X-Head-Time-Millis, fragmentos sq do
  intervalo em paralelo (6 video + 2 audio) sem cookies
  da sessao, verificacao ftyp, concatenacao e remux por
  copia (init ftyp/moov repetido removido dos
  fragmentos seguintes por parse de caixas ate ao
  moof); falha cai para o HLS intacto. HLS de reserva
  reordenado: visionos anonimo (sem n/PO token),
  web_safari anonimo, android_vr anonimo (muxado mas
  gated apos ~60 s), web_safari com cookies so no fim;
  cookies so sao enviados quando a extraccao os usou.
- Leitor de video mostrava a sobra do ultimo video por
  milissegundos ao abrir um novo (relato dele, mesma
  1.0.57, ajuste): causa -- uma so SurfaceView
  reutilizada (Cofre e Recentes) guarda o ultimo frame
  no buffer; release() parava o player mas nao limpava
  esse frame, e ao abrir outro video a surface ficava
  visivel durante o prepareAsync, por isso o compositor
  mostrava o frame antigo ate o novo desenhar o
  primeiro (no Cofre, tambem por baixo do spinner de
  desencriptacao). onPrepared e cedo demais para
  descobrir (preparado nao e frame no ecra).
  Alternativas rejeitadas: alternar a visibilidade da
  surface (recria-a, risco do video preto so com som ja
  visto) e lockCanvas a pintar preto (corrida com o
  decoder/compositor; surface destruida com o painel
  fechado). Solucao: cortina preta opaca sobre a surface
  (por baixo da capa de audio/imagens e dos controlos),
  posta em release()/ao abrir -- fechar, desencriptar e
  navegar ficam cobertos antes de qualquer desenho -- e
  retirada so em MEDIA_INFO_VIDEO_RENDERING_START
  (primeiro frame novo no ecra); audio sem faixa de
  video tira-a no onPrepared, e se algum aparelho nao
  enviar o rendering start, a posicao a avancar
  (>300 ms no tick) tira-a como reserva. Erro mantem
  preto com controlos; buffering a meio nao poe cortina.
- Trecho de live sozinho a 0,07 MB/s (relato dele,
  mesma 1.0.57, ajuste): estudo com a tabela inteira
  dos testes dele -- 6 ligacoes segmento inteiro
  0,06; 12 ligacoes Range 1 MB + HEAD pico 1,88/media
  1,04 (melhor); 24 ligacoes ~1,0; 24-96 sem Range
  0,56; Range 2 MB 0,65; range= 8 MB no URL 0,19;
  melhor base + sub-blocos + porta 20 licencas 0,07
  sozinha. Hipoteses refutadas pelos testes: falta de
  paralelismo (24-96 nao somaram), range= no URL
  (piorou), porta famintar a live sozinha (12
  licencas por download = melhor configuracao; audit
  de acquire/release sem vazamentos). Padrao que fica:
  velocidade cai monotonicamente com o tamanho do
  pedido -- rajada inicial e depois ritmo de
  reproducao no resto do pedido; pedidos curtos
  colhem rajadas. E o colapso para 0,06-0,07 comecou
  com a porta global (antes 0,56-1,88; porta 12: 0,20
  contra 5,42 do normal; porta 20: 0,07 sozinha e
  0,06 contra 7,73 do normal simultaneo -- rede
  provada boa): assinatura de uma so ligacao
  efectiva, apesar de a auditoria de acquire/release
  nao achar vazamento. Alternativas rejeitadas: DASH sq=
  (sem prova, risco de remux alto as cegas), limitar
  downloads (viola a fila), mais reconexoes (churn
  provado). Solucao: blocos Range de 256 KB (eram
  1 MB) distribuidos pela fila, 12 trabalhadores
  (eram 24, metade a espera de licenca da porta),
  mantidos HEAD, cookies, keep-alive, reconexao so
  de ligacao parada e porta 20/12. Log diz blocos e
  tamanho do Range para o proximo diagnostico.
- Trecho de live a 0,20 MB/s com download normal
  simultaneo a 5,42 MB/s (relato dele, mesma 1.0.57,
  ajuste): estudo -- sozinha, a melhor configuracao da
  live usa 12 ligacoes (pico 1,88 / media 1,04 MB/s,
  ~85 KB/s ritmados por ligacao HLS) e o normal usa 8;
  a porta global de 12 licencas no total garantia que
  um deles ficava sem a sua configuracao provada, e a
  espera tryAcquire(250 ms) em ciclo abandonava a
  posicao na fila «justa» 4x/s, favorecendo quem cicla
  blocos de 2 MB em ~3 s (normal) contra blocos
  ritmados de ~12 s (live): a live ficava com 2-3
  ligacoes efectivas. Alternativas rejeitadas: mais
  trabalhadores/range= (refutados em testes dele),
  limitar downloads simultaneos (viola a regra da
  fila), DASH sq= sem prova de ser mais rapido e com
  risco de remux. Solucao: ConnectionGate com 20
  licencas no total (8 normal + 12 live), maximo 12
  por download, fila FIFO com bilhete que nao perde o
  lugar (pausa/cancelar retiram o bilhete; tecto por
  download nao bloqueia quem vem atras), release por
  download, pool keep-alive http.maxConnections 24.
  Ligacoes da live sao ritmadas e quase nao consomem
  largura, por isso 20 abertas nao recriam a contencao
  das ~40 (o churn era reconexao por lentidao +
  disconnect por bloco, ja tratados). Se a ligacao
  estiver saturada, a live ganhar velocidade tira-a ao
  normal -- e a divisao justa, nao largura nova; o
  tecto da live sozinha continua ~1,04 MB/s de media
  medidos, nao o maximo da conexao.
- Downloads simultaneos lentos (0,33+0,90+0,12 MB/s,
  mesma 1.0.57, ajuste): causa -- cada caminho
  dimensionava ligacoes como se estivesse sozinho
  (normal 8, trecho 8, live 24, yt-dlp 8 fragmentos;
  tres downloads ~40 ligacoes), cada ligacao caia
  abaixo dos 128 KB/s e era fechada/refeita de 5 em
  5 s (churn TLS), e cada bloco de 2 MB fazia
  disconnect mesmo lido ate ao fim. Solucao: porta
  global ConnectionGate de 12 ligacoes abertas no
  total, licenca por bloco (1-2 MB) com rotacao justa
  entre downloads (sozinho nada muda: normal 8, live
  12 da melhor configuracao medida); keep-alive em
  bloco lido ate ao fim (disconnect so em falha/
  pausa/lenta); com varios downloads a reconexao por
  lentidao so para ligacao praticamente parada
  (<32 KB/s aos 8 s); fragmentos do yt-dlp divididos
  pelos downloads activos; pausar a live liberta a
  licenca em vez de a segurar.
- Inspecao de codigo, mesma 1.0.57 (ajuste, sem subir
  versao): Recentes de 300 em 300 ms ja nao relê/parseia/
  ordena/serializa o JSON inteiro quando o registo nao
  mudou (DownloadStore.version; sonda de eliminados
  continua sobre a lista mostrada); DownloadStore nao
  reescreve sem mudanca (update/setThumb/setUri/
  setDuration; terminal repetido nao move finished_at;
  Repetir terminado numa so escrita); ThumbLoader --
  mesma capa pedida por varios cartoes espera partilhada
  e todos recebem (o segundo ficava sem capa), ficheiro/
  video local tambem deduplicados, alvo lido na UI,
  bitmap original reciclado apos escalar e leitura de
  capa com tecto de 32 MB; DurationFetcher gzip com
  Locale.ROOT.
- Notificacao unica por download, mesma 1.0.57 (ajuste, sem
  subir versao): a notificacao do servico foreground passa a
  ser a do download principal (titulo/progresso/Pausar/
  Cancelar) em vez de um resumo «Downloads em curso» ao lado
  da dele -- duas notificacoes para um so download. Paralelos
  alem do principal mantem a sua; principal terminado/
  cancelado promove o seguinte; pausado principal passa a
  notificacao propria com Retomar quando o servico fecha.
- Trecho de live a decorrer (novo, sobe a versao na
  entrega): utils/LiveInfo detecta is_live/live_status
  e guarda o inicio por link; a «duracao» e o decorrido,
  calculado a cada leitura (nunca congelado em cache).
  DurationFetcher: fontes leves leem isLive +
  startTimestamp, yt-dlp imprime is_live/release_timestamp;
  SizeFetcher/ClipPreviewFetcher registam/limpam o estado
  (live terminada deixa de mostrar «em direto»); MP3
  completo sem tamanho inventado. Dialogo: «Em direto
  ha ...», Trecho com >4 min de live. ClipController:
  linha do tempo cresce com o decorrido, trecho inicial
  ultimos 1:30 a terminar 30 s antes da borda, fim
  limitado a 15 s antes da borda ao confirmar.
  Download: download/clip/LiveClipDownloader +
  HlsPlaylist -- playlist HLS (master/media, variante ate
  maxHeight; YouTube sem HLS no visionos extrai
  web_safari), segmentos do intervalo pela linha do
  tempo da playlist (PROGRAM-DATE-TIME absoluto quando
  existe), pausa/cancelar, remux local
  MP4/M4A por copia ou MP3 192 kbps. Inicio fora da
  janela DVR devolve false sem entregar outro intervalo;
  qualquer falha cai para o --download-sections intacto.
  Tamanho do trecho de live fica indisponivel (sem
  tamanho real do inteiro), sem numero inventado.
  Velocidade presa a 0,06-0,07 MB/s corrigida na mesma
  1.0.57 (ajuste, sem subir versao): causa -- os segmentos
  HLS iam inteiros, um por ligacao (6), sem Range nem
  reconexao, e sem os cookies da sessao que o segmentado
  manda no YouTube; o googlevideo estrangula ligacoes
  assim sem melhorar, e qualquer falha de
  playlist/segmento desistia em silencio para o ffmpeg
  numa so ligacao (a mesma velocidade). Agora segmentos
  sondados por HEAD e partidos em sub-blocos Range de
  1 MB, 12 ligacoes com arranque escalonado, ligacao
  lenta (<128 KB/s passados 5 s, como o
  SegmentedDownloader) fechada e refeita com retoma por
  Range sem perder nem recontar bytes, cookies da
  sessao, segmento incompleto nao se remuxa, e segunda
  tentativa com extraccao web_safari fresca antes de
  desistir para o --download-sections. Ainda a 1,88 MB/s
  no ecra / 1,04 MB/s de media (relato dele, mesma
  1.0.57): causa -- 1,88/12 ligacoes = ~150 KB/s por
  ligacao, acima do limiar de reconexao de 128 KB/s,
  nenhuma ligacao era refeita, e o HLS de live e
  ritmado por ligacao; a sondagem HEAD de todos os
  segmentos antes do primeiro byte arrastava a media.
  Agora 24 ligacoes, sem sondagem com segmentos que
  cheguem (>=48, segmento inteiro por bloco com a
  mesma reconexao/retoma), blocos de 2 MB quando sonda
  (sonda a 16 ligacoes), reconexao abaixo de 256 KB/s
  passados 4 s, keep-alive entre blocos e retry com
  espera em falhas sem progresso. Ainda a 1,04 MB/s
  (relato dele, mesma 1.0.57, so trechos de live):
  causa -- com 24 ligacoes a 1,04 MB/s cada uma faz
  ~43 KB/s, abaixo do limiar de 256 KB/s, TODAS eram
  fechadas/refeitas a cada 4 s (churn de TLS/Range,
  janela TCP a zero) e 24 ligacoes ritmadas nao chegam
  ao maximo da conexao. Agora paralelismo adaptativo
  24 -> 96 em vagas de 24 de 4 em 4 s enquanto a
  velocidade total somar >10% (sem ganho, fica no tecto
  real), reconexao so para ligacao parada (<32 KB/s
  passados 8 s), buffer de leitura 512 KB e progresso
  sem synchronized por leitura. Ainda a 0,56 MB/s
  contra 6,57 MB/s do trecho normal em simultaneo
  (relato dele, mesma 1.0.57): causa -- ao remover a
  sondagem HEAD nos trechos longos, cada segmento passou
  a ir inteiro SEM Range, e pedido aberto ao googlevideo
  e ritmado a velocidade de reproducao (o trecho normal
  vai sempre em Range limitado, por isso nao e ritmado;
  com Range de 1 MB a live ja tinha chegado a 1,88).
  Agora todo o pedido da live e Range limitado de 2 MB,
  com ou sem tamanho conhecido -- o Content-Range da
  primeira resposta diz o tamanho do segmento, sem
  sondagem previa; servidor que ignore Range (200) so e
  aceite no inicio do segmento. Buffer de leitura
  128 KB (512 KB x 96 ligacoes eram ~48 MB de heap).
  Ainda a 0,65 MB/s (relato dele, mesma 1.0.57): estudo
  dos dados -- 6, 24 e 96 ligacoes dao o mesmo tecto
  agregado ~0,6-1,0 MB/s, logo nao e paralelismo nem
  falta de Range; e o caminho do pedido. No googlevideo
  a via rapida conhecida e o parametro range= no URL, e
  o header Range nos segmentos HLS de live e ritmado.
  Agora segmentos googlevideo pedem-se com range=
  limitado de 8 MB no URL (header mantido), com fallback
  para so header se o parametro for ignorado a meio.
  Piorou para 0,19 MB/s (relato dele, mesma 1.0.57):
  hipotese do range= refutada pelo teste -- nos
  segmentos HLS assinados nao e a via rapida do DASH
  VOD. Estudo de todos os relatos: melhor medido foi
  Range header 1 MB + sondagem HEAD (pico 1,88, media
  1,04); mais ligacoes (24-96) nao somaram e pioraram
  por contencao. Agora: range= fora, Range header de
  1 MB, sondagem HEAD paralela (16) reposta para partir
  cada segmento em sub-blocos de 1 MB distribuidos pela
  fila de 24 trabalhadores (como o trecho normal, muitos
  Range curtos), sem vagas adaptativas alem de 24.
- Espaco livre do armazenamento interno no dialogo de
  download e nos Recentes (novo, sobe a versao na
  entrega): utils/StorageSpace le StatFs de
  /storage/emulated/0 e formata como os tamanhos
  (decimal, duas casas). Dialogo: linha sob a duracao,
  actualizada ao abrir/mudar escolha/chegarem tamanhos;
  escolha conhecida com pico (~2x, faixas+mux) acima do
  livre fica a vermelho com «pode nao chegar para esta
  escolha», sem bloquear; tambem no dialogo do trecho,
  sob o tamanho do trecho. Recentes: linha sob o titulo,
  forcada ao abrir e relida no maximo de 5 em 5 s
  (refresher de 300 ms nao le StatFs a cada volta).
  Revisao pre-teste na mesma 1.0.56: «A guardar» MOVE o
  ficheiro (mesmo volume) em vez de copiar -- sem
  duplicar nem exigir 2x nessa fase, copia so como
  reserva se o rename falhar (status WhatsApp continua
  a copiar, original intacto); actualizacao forcada do
  yt-dlp (403) ja nao corre com outro download a
  executar, nao corre em paralelo com a diaria, e so
  marca ytdlp_updated_at depois de actualizar.
  Tamanho indisponivel frequente no Facebook + cores do
  spinner, mesma 1.0.56 (ajuste, sem subir versao): causa
  -- as faixas que o yt-dlp entrega do manifesto DASH do
  Facebook vem com protocol http_dash_segments e URL
  direto fbcdn, sem filesize; a escolha de formatos
  aceitava-as (so exclui m3u8) mas SizeProbe recusava
  sondar qualquer protocolo com "dash", por isso video
  (e a faixa de audio a somar) ficavam sem tamanho e o
  dialogo nao podia decidir face ao espaco livre; o MP3
  aparecia porque e calculado da duracao. Agora so
  manifesto/playlist (.mpd/m3u8) e recusado;
  http_dash_segments sonda-se por Range bytes=0-0 ao
  ficheiro inteiro (fragmentos: um so sonda o ficheiro,
  varios somam filesize/sondas em paralelo ate 32,
  intervalos do mesmo ficheiro nao duplicam), HEAD de
  reserva se o CDN recusar Range, timeouts 2,5/3,5 s e
  espera pelo conjunto ate 6 s (antes 1,5 s/2 s, curto
  em 4G lento). Continua sem estimativa: sem resposta
  exacta, «tamanho indisponivel». Spinners (qualidade/
  audio no dialogo, qualidade no trecho) com layouts
  proprios spinner_item/spinner_dropdown_item em
  @color/text_primary sobre @color/surface: o
  simple_spinner_item do sistema trazia texto preto,
  ilegive no fundo escuro (1080p/MP3).
- Facebook com uma so qualidade e sem tamanho (YouTube
  bem), mesma 1.0.56 (ajuste, sem subir versao): causa --
  muitas vezes, nao sempre, a extraccao do Facebook so
  traz os progressivos hd/sd, que o extractor entrega sem
  resolucao nem codec; a escolha por niveis exige
  height>0, ficavam de fora e sobrava uma opcao (1080p do
  info.height) sem formato para sondar. O manifesto DASH
  (todas as qualidades) perde-se quando a busca dele
  falha em rede lenta: socket-timeout da extraccao de
  tamanhos sobe de 3 s para 8 s nos hosts do Facebook.
  Sem formatos com altura, hd entra no nivel maximo
  (qualidade pelo lado curto do info: 720x1280 = 720p) e
  sd como opcao 360p nominal, com selector exacto
  hd/sd e tamanho sondado por Range ao ficheiro fbcdn;
  com DASH presente nada muda. Preferencia do dialogo
  passa a qualidade mais proxima de 720p (empate para a
  maior), para [1080, 360] nao abrir no sd.
- Erro 403, mesma 1.0.55/219 (ajuste, sem subir versao):
  causa -- sem sessao, o 403 desistia antes dos retries
  que o resolvem. Fora do YouTube e sem cookies, o
  primeiro 403 era logo final (sem retry generico, sem
  actualizar o yt-dlp); no YouTube anonimo, a
  actualizacao forcada do yt-dlp exigia cookies e nunca
  chegava. Agora 403 entra sempre na cadeia em modo
  seguro (1 fragmento, sem blocos HTTP/Range), a
  actualizacao forcada + retry generico correm com ou
  sem sessao (sem repetir anonimo igual pos-actualizacao),
  Facebook 403 tambem tenta a rota alternativa
  (hosts oficiais/fbcdn), e a deteccao de 403 olha as
  causas da excepcao e «status code 403».
- Organizacao na mesma 1.0.55/219 (ajuste, sem subir
  versao; comportamento igual, metodos gigantes nao
  tocados): codigo morto fora (3 metodos, 25 strings
  realmente nao usadas -- 7 das 32 da auditoria eram
  usadas com R.string partido em linhas --, drawables
  bg_card_playing/ic_clip, imports mortos); ficheiros
  da raiz de ui/ nos subpacotes proprios (Vault* ->
  ui/vault, RecentsController -> ui/recents,
  MusicController -> ui/music, Status* -> ui/status,
  PrivateWebView -> ui/browser, manifest/layout
  actualizados); duplicacao reduzida (formatDuration
  fora das interfaces Host, chamada directa a
  FormatUtils; wrappers delegados do YtDlpService
  apagados, chamadas directas a FormatUtils/
  YtDlpRuntime/DownloadStarter/SizeFetcher/
  ClipPreviewFetcher/StaleStateCleaner/PausedJobs;
  sanitize/extensionOf unicos em FileUtils; decode
  amostrado unico em VaultBitmaps; rename-ou-copia
  unico em FileUtils; cookies dos previews unicos em
  CookieHelper); download/ subdividido em engine/
  fetch/direct/clip/facebook (native e palavra
  reservada Java) e Vault* de services/utils em
  services/vault e utils/vault, manifest actualizado.
- Facebook, rota alternativa automatica (novo, sobe a
  versao na entrega): em rede onde a app oficial funciona
  mas a web nao chega (Mocambique: yt-dlp «Unable to
  download webpage: [Errno 101] Network is unreachable»
  em www.facebook.com), so depois de a rota normal falhar
  com erro de rede tenta --force-ipv4 no original e nos
  hosts oficiais m/web, e o ficheiro directo fbcdn
  resolvido via graph/b-graph, plugins/video e paginas
  m/mbasic/touch/web com a sessao (download/FacebookFallback
  + DownloadEngine.tryFacebookFallback). Navegador interno:
  pagina principal do Facebook a falhar por rede roda
  www -> m -> mbasic -> touch -> web, cada host uma vez
  por abertura. Onde a rota normal funciona (Portugal)
  nada muda; nao contorna login/privacidade. Se todas as
  rotas falharem, mensagem em portugues a dizer isso.
- Recentes: reproducao no leitor interno (novo, sobe a
  versao na entrega). Tocar num concluido abre o mesmo
  leitor avancado do Cofre sem PIN nem FLAG_SECURE
  (captura permitida), video por URI sem copiar/
  desencriptar e audio com capa + controlos; anterior/
  seguinte e fim da reproducao navegam os concluidos
  presentes na ordem da lista, voltar fecha para a
  lista. Trancar/sair do Cofre e onPause nao fecham o
  leitor dos Recentes (onPause so pausa); brilho/volume
  lembrados esquecem-se ao fechar, sem vazar para o
  Cofre. Playlist em ui.recents.RecentsPlayer; modo
  Recentes em VaultPlayerController.showRecent.
- Correcao na mesma 1.0.54/218 (revisao pre-teste do
  leitor dos Recentes, ajuste de funcionamento sem
  subir versao): video ja nao abre preto so com som
  (surface ligada ao nascer e no onPrepared, tambem no
  Cofre); sair/voltar a app e retomar repoe o tick de
  tempo/seekbar e FLAG_KEEP_SCREEN_ON so enquanto toca
  (pausa/fim/erro/fechar limpam; sem reproducao em
  fundo); item eliminado/corrompido salta na playlist
  na direcao pedida, sem loop (sem seguinte: controlos
  + icone play + toast uma vez) e erro do MediaPlayer
  nos Recentes salta para o seguinte tocavel (no Cofre
  mantem o erro); capa do audio descodificada em
  tamanho grande com chave de cache propria (cartoes
  intactos); velocidade/repetir repostos ao fechar/
  trocar Recentes<->Cofre e cadeado reaparece apos
  avanco automatico com controlos bloqueados.
- Dialogo «Duracao desconhecida / tamanho indisponivel»
  no Mais: o FAB abria o dialogo com o URL da pagina
  inicial/feed (https://m.youtube.com/) — navegacao SPA
  do YouTube mobile sem onPageStarted e video a tocar em
  pre-visualizacao no feed — e a extraccao desse URL e
  vazia. Agora doUpdateVisitedHistory segue o URL real,
  PlayingVideoResolver resolve o video concreto a tocar
  na pagina antes de abrir o dialogo, e pagina
  inicial/feed sem video resolvido nao abre dialogo
  vazio (pede abrir o video). Deteccao JS corrigida
  (v.paused, nao v.mediaPause.isPaused()).
- HTTP 416 (Range Not Satisfiable): retomar com
  --continue um .part ja completo ou maior que o formato
  (faixa nativa terminada e a outra/mux falhou, ou retry
  generico com formato mais pequeno e o mesmo nome) pedia
  Range a partir do fim do ficheiro; todos os retries
  reutilizavam a mesma pasta e repetiam o 416 ate ao
  Falhou. Agora: faixa nativa completa fica com o nome
  final (sem .part), parcial maior que o formato apaga-se,
  e qualquer retry apos 416 apaga os .part e recomeca
  limpo (DownloadErrors.isRangeError). Segmentos/nativo
  sequencial ja nao tratam 416 como faixa completa.
- Percentagem sempre perc = parcial/total x 100 dos
  bytes mostrados (ProgressUtils.percent), em todo o
  lado: yt-dlp (antes percentagem por faixa do
  callback: 431,40/500,11 MB = 86% mostrado «54%»),
  nativo (antes bytes locais da tentativa), trecho,
  pausado/restaurado, converter e apresentacao nos
  Recentes (registo antigo recalculado do x/y).
- Velocidade presa baixa: faixa nativa descarrega em ate
  8 segmentos Range em paralelo (SegmentedDownloader,
  pausa/reinicio retomam por segmento; arranque
  escalonado). Sem filesize no JSON o tamanho exacto e
  sondado em paralelo antes (era isso que deixava os
  segmentos inactivos e a faixa numa so ligacao a
  0,06-0,13 MB/s); parcial sequencial antigo e
  distribuido pelos segmentos em vez de recusar o
  paralelo. Ligacao lenta (<128 KB/s apos 5 s) fecha e
  refaz o Range; sequencial em blocos de 2 MB e yt-dlp
  com --http-chunk-size 256K + --throttled-rate 100K.
  Trechos idem: fatia DASH (sidx) em segmentos paralelos
  + corte local, reserva --download-sections.
- v1.0.52: revisao pre-teste da v1.0.51. O spinner de
  qualidade do trecho nao mandava quando a qualidade
  escolhida nao era a maxima nem a segunda do dialogo
  (ex.: 360p num video 1080/720): o download herdava os
  format_ids de 1080 do dialogo, que se sobrepoem ao
  maxHeight no pedido yt-dlp, e o f_size esperado do
  progresso vinha tambem do inteiro de 1080. Agora o
  selector/tamanho do dialogo so servem para a qualidade
  maxima (ou pedido acima dela) e para a segunda; nas
  outras, a escolha generica respeita a altura pedida e
  o esperado do trecho vem dos formatos escolhidos.
- v1.0.36: revisao pre-teste da v1.0.35. O Trancar dos
  Recentes so marcava «a decorrer» depois de verificar/
  criar o PIN em fundo: durante a derivacao, sem sinal
  nenhum, um segundo toque em Trancar abria outro dialogo
  e lancava um segundo Trancar em paralelo sobre os mesmos
  originais/indice (o ultimo a gravar o indice apagava as
  entradas do primeiro, com os originais ja apagados).
  Agora reivindica logo ao tocar (cancelar/falhar liberta),
  abrir o Cofre durante um Trancar avisa em vez de carregar
  o indice antigo e gravar por cima das entradas novas, e o
  toast «A trancar» vai sempre na thread da UI.
- v1.0.20: revisao pre-teste da v1.0.19. Na selecao dos
  Recentes, o botao de pausa do cartao ativo ja nao reaparece
  no refresh rapido; a contagem de selecionados atualiza se
  um registo sair da lista; limpar o campo de endereco num
  site volta o botao a «Ir» (nao fica «Fechar»); Trancar com
  outra mudanca para o Cofre a decorrer avisa em vez de nao
  fazer nada em silencio.
- v1.0.14: revisao da v1.0.13 antes do teste. Cookies da
  sessao, cache da extraccao (URLs assinados) e temporario
  desencriptado do Cofre saem da pasta partilhada
  MultiDownloader/.private/temp para a cache interna da app
  (apagados no fim; copias antigas partilhadas sao limpas):
  em texto simples eram a sessao e o video do Cofre ao
  alcance de qualquer app com acesso ao armazenamento. O
  resto continua em .private (Cofre encriptado, downloads/
  parciais, capas, temporarios de download). Cofre sem
  autorizacao ja nao abre «vazio» com qualquer PIN nem grava
  por cima se o indice desaparecer. Retomar um pausado sem
  autorizacao mantem parciais e volta a Pausado (antes
  apagava-os); sem autorizacao nao se gastam dados em
  metadados/capa nem no download directo do navegador. Se o
  gestor de transferencias recusar .private/temp ja a
  descarregar, repete a mesma versao no destino publico.
  Limpeza de orfaos passa a apanhar .part esquecidos e corre
  ao voltar das Definicoes apos autorizar.
- v2.91: revisao da v2.90 antes do teste. Os tamanhos dos
  Recentes concluidos passam a ser formatados dos bytes
  exatos guardados no registo (size_bytes), com duas casas
  decimais em KB/MB/GB. Itens antigos, que so tinham o texto
  ja formatado («96,8 MB»), sondam o tamanho real do
  ficheiro guardado uma vez e persistem-no; sem ficheiro,
  mantem-se o texto antigo.
- v2.84: revisao da v2.83 antes do teste. O tamanho do MP3
  no dialogo/Recentes era so duracao x 24 KB/s, sem a capa HQ
  embutida nem a tag ID3: o numero ficava abaixo do ficheiro
  guardado e corrigia no fim. Agora a capa e sondada (Range)
  em paralelo e somada ao tamanho; na entrega progressiva o
  MP3 fica «a obter tamanho...» ate esse valor final, em vez
  de mostrar um numero baixo que depois sobe. O «A converter»
  do MP3 tambem conta a capa no tamanho esperado (ja nao bate
  nos 99% a esperar pelo embed).
- v2.83: MP3 de 320 para 192 kbps (ficheiro ~40% mais
  pequeno; threads de conversao de volta a 0) e tamanhos do
  dialogo/Recentes a acompanhar (duracao x 24 KB/s).
- v2.82: tentativa de reduzir memoria da conversao MP3 com
  2 threads (revertida na v2.83: o pedido era tamanho final
  menor, nao memoria).
- v2.81: capas em alta qualidade: pesquisa de musica com
  hqdefault (480x360), capa guardada/embutida na maior
  resolucao disponivel (maxresdefault ate 1280x720, com
  fallback), conversao da capa para JPG com q:v 2 e cache
  de capas (ThumbLoader) sem reduzir abaixo do cartao.
- v2.80: «A converter... X%» pelo crescimento real do
  ficheiro de saida (sondado a cada 200 ms): MP3 contra o
  tamanho esperado, juncao video+audio contra a soma das
  faixas; nunca recua nem fica preso em 0%.
- v2.79: dialogo de tamanhos rapido: entrega progressiva
  (qualidades/tamanhos conhecidos logo, sondas completam o
  resto), cache por ID do video, inicializacao uma vez por
  processo e YouTube anonimo primeiro (cookies mudavam para
  clientes mais lentos e a actualizacao diaria prendia o
  dialogo).
- v2.78: dialogo limpo com 4 opcoes: video qualidadeMax,
  video um nivel abaixo, audio M4A e audio MP3 (320 kbps,
  capa e letra .lrc), com tamanho no dialogo e detalhes
  sem texto a mais.
- v2.77: tamanho final exacto no dialogo nas duas
  qualidades de video e no audio: filesize real ou sonda
  Range ao URL directo, somando video+audio em faixas
  separadas; sem tamanho exacto nao mostra numero.
- v2.76: qualidades do dialogo pela regra qualidadeMax =
  min(altura maxima real, 1080) e um nivel abaixo (ex.:
  original 720p -> 720p/480p; 4K -> 1080p/720p), tamanhos
  so do filesize real e segunda opcao escondida se so
  houver um nivel.
- v2.75: revisao da v2.74 antes do teste, a continuar a
  rapidez. O pre-aquecimento corria sem o cadeado que protege
  a inicializacao (podia inicializar ao mesmo tempo que um
  download/metadados/pesquisa) e so aquecia o yt-dlp: a
  conversao pagava o FFmpeg no primeiro download. Agora ha
  uma inicializacao central serializada (yt-dlp + FFmpeg)
  usada em todo o lado, o pre-aquecimento corre uma vez por
  processo e tambem faz a actualizacao diaria do yt-dlp em
  fundo ao abrir a app (se nenhum download estiver a correr),
  tirando-a do «A preparar» do primeiro download do dia.
- v2.74: pre-aquecimento do yt-dlp em segundo plano ao
  abrir a app: o primeiro download ja nao paga a
  inicializacao do Python em «A preparar» (cadeado e
  FFmpeg corrigidos na v2.75).
- v2.73: revisao da v2.72 antes do teste. O nivel de
  compressao 0 do libmp3lame e o MAIS LENTO (0=melhor
  algoritmo, 9=mais rapido): a v2.72 tornou a conversao
  MP3 ~5x mais lenta em vez de acelerar. Agora usa 7
  (mesmos 320 kbps). A percentagem de «A converter» ja
  nao recua para 0% nas linhas EmbedThumbnail/Metadata,
  a barra dos Recentes mostra a percentagem (estava
  indeterminada) e o registo ja nao fica com os 100% do
  download por cima do inicio da conversao.
- v2.72: tentativa de acelerar a conversao MP3 (nivel
  de compressao invertido, corrigido na v2.73).
- v2.71: ao comecar «A converter», um pendente comeca
  logo o processo de download.
- v2.70: estado «A converter... X%» com percentagem
  (tempo convertido / duracao), grupo 1 dos Recentes.
- v2.69: sufixo -AAAAMMDDHHMMSS so quando o titulo do
  video do Facebook e so «Facebook».
- v2.68: Recentes por ordem de estado (descarregar/
  guardar, preparar, pendente, falhou, concluido) e
  fim da pausa visual nos 100% antes de «A guardar».
- v2.67: revisao da v2.66 antes do teste. No audio, a espera
  pela letra (ate 15 s) vinha antes do «A guardar»: o estado
  ficava em «A descarregar» 100% e o pendente seguinte so
  entrava em «A preparar» depois dessa espera. Agora entra em
  «A guardar» e liberta o lugar logo no fim do download, e a
  espera pela letra acontece ja nesse estado. Removido o
  semaforo morto do lugar unico de download da v2.65.
- v2.66: quem termina de preparar vai directo a descarregar,
  sem esperar por ninguem (sai a espera pelo lugar unico da
  v2.65); 2 a preparar enquanto um descarrega e, quando um
  entra em «A guardar», o pendente seguinte entra em
  «A preparar» pela sequencia.
- v2.65: fila em pipeline: 1 a descarregar + 2 a preparar;
  ao entrar em «A guardar», o proximo preparado comeca a
  descarregar e entram pendentes a preparar.
- v2.64: revisao da v2.63 antes do teste. O fallback anunciado
  nao existia no caminho mais comum: se o cliente visionos
  recusasse o video (idade, kids, live) e nao houvesse cookies,
  o download falhava de vez; com cookies, o retry perdia a
  sessao. Agora a segunda tentativa e sempre o cliente por
  omissao com os cookies, e so depois sem cookies. A reproducao
  e o prefetch da Musica tambem usam visionos primeiro (o
  prefetch pagava o desafio JS 10 vezes a competir com os
  downloads), com fallback para o cliente por omissao.
- v2.63: cliente visionos do YouTube como caminho rapido
  (sem o desafio JS de 10-16 s por extraccao do cliente por
  omissao) no download, metadados e tamanhos do dialogo;
  fragmentos concorrentes de 16 para 8.
- v2.62: auditoria a todo o projecto: cookies so para o
  proprio URL em HTTPS, truncagem dos 30 registos ja nao apaga
  activos/pendentes, prefetch de musica aproveitado, callbacks
  param ao fechar, ficheiros de cookies apagados, validacao de
  links directos por tamanho real, estado do Inicio visivel,
  voltar na Musica, cartao legivel em dark mode, backup off.
- v2.61: «A preparar» mais curto sem trocar de cliente do YouTube
  (o cliente android da v2.59 nao tinha formatos). A extraccao
  feita para o dialogo de opcoes e a dos metadados do pendente
  sao reutilizadas pelo download (--load-info-json) em vez de
  extrair segunda vez; se os URLs tiverem caducado, extrai de
  novo como antes. A letra so arranca ao primeiro byte e tambem
  reutiliza o JSON; metadados com timeout curto/sem retries e
  no maximo 2 extraccoes de metadados ao mesmo tempo; a
  actualizacao diaria do yt-dlp regista a tentativa mesmo se
  falhar (antes repetia em todos os downloads).
- v2.60: revisao da v2.57 antes do teste: cancelar em «A preparar»
  ja nao descarrega na mesma nem prende o pendente atras; cancelar
  no «A guardar» + Repetir imediato apaga so o ficheiro da execucao
  cancelada (antes ficava orfao ou apagava o novo); cancelar tardio
  ja nao transforma Guardado em Cancelado; Início diz Cancelado/
  Falhou/Guardado pelo ultimo a terminar; espera pela letra no
  maximo 15 s no total e o fallback LRCLIB usa a duracao real
  (guarda dos 20 s); duracao tardia aparece no cartao Guardado;
  menu dos Recentes usa o estado no momento do toque; registos
  presos de um processo morto passam a Falhou com Repetir.
- v2.57: revisao da v2.56 antes do teste com 4-5 downloads: menu dos
  Recentes passa a mostrar Repetir logo apos cancelar um pendente
  (antes ficava com Cancelar/Priorizar do estado antigo); Remover e
  Limpar ja nao apagam registos pendentes/em curso (o download
  guardava o ficheiro invisivel); progresso do Inicio ja nao fica
  preso num Cancelado; metadados tardios ja nao pisam o detalhe de
  um Guardado nem a execucao nova apos Repetir; detalhe do video com
  tamanho desde o inicio (cache do dialogo); cancelar ja no
  «A guardar» apaga o copiado em vez de passar a Guardado; mesmo
  link em audio depois de video guardado cria entrada nova sem
  perder o registo anterior; Priorizar confirma com mensagem.
- v2.56: revisao da v2.55 antes do teste: o pendente passa a
  «A preparar» no instante em que sai da fila (antes so quando a
  thread acabava de inicializar o yt-dlp); cancelar um pendente
  tira-o ja da fila; cada execucao tem pasta/processos/cookies
  proprios e so a execucao actual escreve o estado, por isso
  Cancelar+Repetir imediato ja nao faz a execucao antiga apagar
  os ficheiros da nova nem pisar-lhe o estado (o Repetir reutiliza
  o id). README/versionCode corrigidos (estavam a 104).
- v2.55: quando um download e guardado, o proximo pendente sai
  para «A preparar» (antes o lugar libertava logo ao comecar a
  descarregar); no maximo 2 activos ao mesmo tempo.
- v2.54: fila a serio (revisao das v2.51-v2.53 antes do teste):
  Priorizar move o pendente para a frente da fila (antes arrancava
  um segundo download duplicado, sem cookies e sem a altura
  escolhida); os pendentes buscam os metadados enquanto esperam,
  com cookies e na pasta propria (antes sem cookies, em duplicado
  ao arrancar e com a letra numa pasta partilhada).
- v2.53: pendentes buscam metadados enquanto esperam.
- v2.52: dois a preparar e Priorizar nos pendentes.
- v2.51: estado Pendente e fila por sequencia.
- v2.50: fragmentos simultaneos 8 para 16 e blocos HTTP maiores.
- v2.49: revisao do Cancelar/Repetir/notificacoes da v2.48 antes
  do teste: cancelar ja nao reinicia o download sem cookies nem
  vira «Falhou», cancelar em fila impede o arranque, Repetir
  mantem audio/video e altura originais (antes um audio falhado
  repetia como video) e reutiliza a entrada cancelada sem
  duplicar, e cada notificacao mostra o titulo do seu download.
- v2.48: botao Cancelar na notificacao e no menu dos Recentes,
  Repetir nos falhados/cancelados e uma notificacao por download
  em paralelo.
- v2.47: correcao dos 3 downloads em paralelo (v2.45): cada
  download usa a sua pasta temporaria (antes partilhavam a mesma
  e um podia apanhar/apagar o ficheiro e a letra do outro);
  inicializacao/atualizacao do yt-dlp serializada; metadados com
  processo proprio por download; letra LRCLIB em paralelo tambem
  quando titulo/duracao ja sao conhecidos.
- v2.46: sem consulta de metadados redundante quando titulo/
  duracao ja sao conhecidos (pesquisa/dialogo); download sem
  verificacao formato a formato — sai do «A preparar» mais cedo.
- v2.45: 3 downloads em paralelo (antes um de cada vez na fila).
- v2.44: dialogo mostra «a obter tamanho...» enquanto obtem.
- v2.43: tamanho inicial so quando e o filesize real; sem
  estimativa por bitrate que depois corrigia.
- v2.42: correcao do fecho ao abrir (layout da tela inicial).
- v2.41: tamanho no dialogo com pre-carregamento + cache, como
  na pesquisa de musica.
- v2.41 (detalhe): metadados/tamanhos do diálogo pré-carregados mal o
  vídeo é detetado no navegador e reutilizados do cache (sem
  segunda consulta ao yt-dlp); timeout de 3 s sem repetições;
  tamanho do áudio = MP3 a 320 kbps e sem somar faixa de áudio
  a formato progressivo; se a consulta falhar, o diálogo deixa
  de ficar em «a obter tamanho...».
- v2.39: consulta de tamanhos sem verificar formatos, com
  timeout curto e sem repetições longas.
- v2.36: enquanto baixa os metadados o estado é «A preparar»;
  só passa a «A descarregar» depois do primeiro byte.
- v2.33: capa/duração/tamanho conhecidos da pesquisa aparecem nos
  Recentes desde o início; removido o botão «Abrir pasta de vídeos»
  da tela inicial.

## Estrutura

```text
app/src/main/java/com/sergio/multidownload/
  ui/          MainActivity, ShareActivity e controladores (ficheiros pequenos)
    browser/   navegador interno    clip/     trecho (leitor/timeline)
    download/  diálogo de opções    home/     ecrã inicial
    music/     pesquisa/leitor      nav/      barra inferior
    player/    leitor do Cofre      recents/  Recentes
    status/    Status Saver         vault/    Cofre (lista/picker/PIN/ações)
  download/    YtDlpService (fachada) + motor/fila/metadados/tamanhos/nativo
  services/    runtime yt-dlp, cookies, PIN/chave do Cofre, tags de áudio
  utils/       formatação, ficheiros, URLs, cripto do Cofre, progresso
  models/      DownloadJob e callbacks
  data/        DownloadStore, limpeza de órfãos
    models/    modelos do Cofre e das tags MP4
  lyrics/      LyricsManager (letra .lrc: YouTube original + LRCLIB)
app/src/main/AndroidManifest.xml
app/src/main/res/layout/   Layouts XML (activity_main, panel_browser,
                           panel_recents, item_download, item_platform)
app/src/main/res/values/   strings.xml, colors.xml (claro), styles.xml
app/src/main/res/values-night/  colors.xml e styles.xml (escuro)
app/src/main/res/drawable/ Cartões, botões e FAB
```

## Novidades na v0.2 (2026-12-19)

- Em páginas públicas com várias qualidades embebidas (ex.: Facebook),
  prefere explicitamente a versão HD.
- Se o servidor responder com uma página de login/erro em vez do ficheiro,
  a app não guarda um ficheiro corrupto e explica o que aconteceu.
- O progresso mostra a percentagem e o histórico de downloads mantém a ordem
  (mais recente primeiro).

## v0.3 — navegador interno (2026-12-19)

O teste no telemóvel mostrou que a leitura estática de páginas não chega para
as redes sociais (exigem JavaScript/sessão). A v0.3 adiciona um navegador
interno: abre o link dentro da app, o utilizador inicia sessão se for pedido e
põe o vídeo a tocar; a app deteta os ficheiros de vídeo que a página carrega
(interceção de pedidos + varredura do elemento `<video>`) e o botão amarelo
guarda a melhor versão em Filmes/MultiDownload/video, usando os cookies da sessão.
Se o download direto falhar, o link abre automaticamente neste navegador.

## v0.4 — contador de deteções corrigido (2026-12-19)

No teste da v0.3 (YouTube), o contador de vídeos detetados subia sem parar:
a plataforma entrega o vídeo em muitos segmentos e várias qualidades, e cada
pedido era contado como um ficheiro novo. A v0.4 deduplica por
ficheiro/qualidade (cada `itag` conta uma vez), o botão passa a mostrar só
«⬇ Descarregar vídeo ✓» sem contador, e ao guardar prefere versões com áudio
e vídeo juntos (ex.: itag 22/720p e 18/360p), ignorando faixas só de áudio e
evitando faixas maiores só de imagem sem som.

## v0.5 — validação do ficheiro (2026-12-19)

No teste da v0.4, um vídeo do YouTube «guardou» em menos de 1s e ficou
corrompido (era um segmento, não o ficheiro completo). A v0.5 pede o ficheiro
completo com Range, valida tamanho/completude, assinatura MP4 e duração
reproduzível, tenta automaticamente outra versão se a primeira falhar a
validação e só anuncia sucesso com o tamanho em MB.

## v0.6 — download em segundo plano (2026-12-19)

Sugestão do Sérgio: a app só deteta o vídeo e processa em segundo plano.
O botão de descarregar entrega os candidatos a um serviço em primeiro plano
(DownloadService) que descarrega por blocos de 1 MB com retentativas, valida
o ficheiro, mostra o progresso numa notificação e avisa no fim. Pode fechar-se
a app durante o download.

## v0.7 — área de transferências do sistema (2026-12-19)

Correção pedida pelo Sérgio: em vez de um serviço próprio, o download vai
para o gestor de transferências do Android (DownloadManager), aparecendo na
lista de Transferências com progresso, pausa e cancelar. Um recetor valida o
resultado e, se a versão vier corrompida, põe a seguinte na fila. A deteção
passa também a ler os formatos do player do YouTube e os playable_url
embebidos, e já não altera os parâmetros dos URLs capturados.

## v0.8 — motor de extração NewPipeExtractor (2026-12-19)

Todas as versões capturadas no navegador falharam a validação no YouTube:
eram segmentos/URLs assinados inválidos fora do player. A v0.8 integra o
NewPipeExtractor 0.27.1 (GPL-3.0, jars em `app/libs/`) para YouTube,
SoundCloud, PeerTube, Bandcamp e media.ccc.de: cola o link, prime
«Descarregar vídeo» e as faixas completas com áudio+vídeo vão direto para a
área de transferências. As outras redes continuam pelo navegador interno.
minSdk subiu para 33 (requisito do extrator sem desugaring).

## v0.9 — diagnóstico na notificação (2026-12-19)

A notificação de falha passa a mostrar o último erro exato (estado/motivo/
bytes/URI da transferência), a validação aceita sucesso do sistema com
tamanho plausível sem depender da leitura de duração, e o botão do navegador
interno também usa o extrator quando a página é do YouTube e afins.

## v1.0 — motor yt-dlp (2026-12-19)

Os servidores (YouTube à cabeça) respondiam com 31 bytes aos URLs extraídos
por outros motores. A v1.0 integra o yt-dlp embutido (youtubedl-android
0.18.1 + FFmpeg, via Maven Central), que se atualiza a cada utilização e
descarrega em segundo plano com notificação de progresso, juntando vídeo e
áudio até 1080p. Os
cookies da sessão do navegador interno acompanham o pedido. Links diretos
continuam pelo gestor de transferências do Android. Nota: compilar no
telemóvel/PC com Gradle (o APK fica maior, ~60-80 MB, por trazer Python,
yt-dlp e FFmpeg).

## v1.0.1–v1.0.4 — correções de compilação e destino (2026-12-19)

A compilação no Android Code Studio falhava por falta de `logger-runtime.aar`
nos plugins do IDE; o `build.gradle` raiz remove essa dependência injetada.
O download passou a ir para uma pasta temporária da app e a ser copiado via
MediaStore para **Filmes/MultiDownload/video** (aparece na galeria), com
verificação de nome/tamanho antes de anunciar sucesso. O botão do navegador
interno usa o URL atual da página e, se os cookies da sessão fizerem o pedido
falhar, repete sem cookies. Sérgio confirmou que a v1.0.4 funciona
corretamente nos dois caminhos (colar o link e navegador interno).

## v1.1 — botão flutuante e ecrã de Recentes (2026-12-19)

Pedido do Sérgio: o botão de descarga passa a ser flutuante tipo FAB (amarelo,
circular, canto inferior direito, sempre visível no ecrã principal e no
navegador interno) e há um ecrã **Recentes** onde ver os downloads com título,
estado, barra de progresso ao vivo e detalhe final (tamanho, pasta ou erro),
além da notificação, que se mantém.

## v1.2 — layout humanizado e navegação inferior (2026-12-19)

Barra de navegação inferior (Início, Navegador, Recentes) com o destino
ativo destacado, cartão arredondado para o link, botões arredondados e
FAB acima da barra. Saíram os botões duplicados do ecrã principal.

## v1.3–v1.3.2 — atalhos de plataformas e FAB reativo (2026-12-19)

O navegador abre numa grelha de plataformas (Facebook, YouTube, Instagram,
TikTok, X, Vimeo, Twitch, SoundCloud) com ícones circulares na cor da
marca; o botão ⌂ volta à grelha. Os cookies da sessão são gravados ao
terminar o carregamento, ao fechar o navegador e ao sair da app, para o
login ficar guardado. Dentro do navegador, o FAB só aparece quando a
página atual tem um vídeo pronto a tocar: a verificação corre 16 vezes
por segundo (a cada 62 ms) e limpa as deteções ao mudar de página.

## v1.4 — layouts XML, strings e light/dark mode (2026-12-19)

A interface migrou do Java programático para XML em `res/layout/`, com
drawables próprios. Os textos fixos da interface estão em
`res/values/strings.xml`; as cores claras em `res/values/colors.xml` e as
escuras em `res/values-night/colors.xml`, com temas Material
correspondentes — a app segue o modo claro/escuro do sistema, incluindo a
barra de estado. O Java fica com a lógica: inflar layouts, ligar eventos
e tratar dos downloads. Nota: mensagens dinâmicas de estado/notificação
ainda são compostas no código.

## Notas da v2.0.2

- Corrige o FAB que não aparecia quando se chegava ao vídeo pela barra
  de pesquisa/endereço do navegador: o ciclo de deteção (16x/segundo)
  morria no ecrã de plataformas e nunca era religado nesse caminho.
  Agora o ciclo mantém-se enquanto o navegador estiver aberto e é
  religado ao pesquisar. Deteção do elemento de vídeo também alargada.

## Correções da pesquisa/reprodução de música (2026-12-20)

- A cache de streams passa a ser mesmo preenchida (antes nunca era, por
  isso tocar outra vez na mesma música repetia toda a extração); URLs
  expirados da cache são extraídos de novo automaticamente e a extração
  usa `--no-check-formats` para arrancar mais depressa.
- Tocar em pausa/arrastar a barra durante «A preparar...» já não faz a
  app cair; no fim ou em erro a barra do player fecha.
- O texto de estado da pesquisa («A pesquisar...»/contagem) saiu de vez:
  fica só o skeleton animado (erros e «Sem resultados» continuam visíveis).
- Pesquisar durante um carregamento ou depois de a lista anterior se
  esgotar já não deixa a pesquisa bloqueada; um erro de pesquisa também
  já não prende o skeleton nem impede pesquisar outra vez.

## v2.19 — .lrc que nunca era guardado (2026-12-20)

- A v2.16/v2.17 tentava guardar o `.lrc` em Música/MultiDownload/audio pela
  coleção Files do MediaStore, que o Android recusa para ficheiros de
  texto fora de Download/Documents — a letra nunca chegava a ser
  guardada e o erro era engolido em silêncio. Agora o `.lrc` vai para
  **Download/MultiDownload/audio**, com o mesmo nome do MP3, e a notificação
  diz onde ficou. Para ficar mesmo ao lado do MP3 em Música/ é preciso
  o utilizador autorizar essa pasta uma vez (SAF).
- Só é guardado o `.lrc` da música descarregada (antes apanhava o
  primeiro da pasta temporária, podendo ser de outra música),
  preferindo português a inglês, e os restantes são limpos.
- O retry sem cookies passou a usar exatamente o mesmo pedido: antes
  perdia os kbps máximos (`--audio-quality 0`) e as legendas/.lrc.
- O nome-base do `.lrc` usa o nome real guardado pelo MediaStore
  (incluindo um eventual «(1)» em duplicados).

## v2.21 — letra sem faixas traduzidas (2026-12-20)

- O pedido de legendas `pt.*,en.*` apanhava as faixas automáticas
  traduzidas do YouTube (`pt-en`, `en-de-DE`, ...), que o YouTube
  recusa com HTTP 429, e uma falha deitava fora até a faixa boa já
  descarregada — a letra continuava a não vir. Agora pede só legendas
  manuais pt/en e, se não houver, a automática original (`.*-orig`, a
  letra na língua da música), em tentativas isoladas, com os cookies
  da sessão; o que já tiver caído na pasta conta mesmo se o pedido
  terminar em erro.
- Conversão vtt/srt → `.lrc` sem linhas duplicadas das legendas
  automáticas que rolam, com tempos `MM:SS` e entidades HTML tratadas;
  um `.lrc` vazio já não é guardado nem anunciado.

## v2.24 — .lrc em Music/MultiDownload/audio (2026-12-20)

- A notificação dizia sempre «Letra .lrc em Download/MultiDownload/audio»
  mesmo quando a letra ficava em Music/MultiDownload/audio; agora diz a
  pasta real onde o `.lrc` foi guardado.
- O seletor de pasta abre já em Music/MultiDownload/audio e a autorização
  é validada: autorizar só Music também serve (a app entra/cria a
  subpasta MultiDownload); outra pasta é recusada com aviso, em vez
  de a letra ir parar ao sítio errado em silêncio. Se a autorização
  tiver sido revogada, a app volta a pedi-la.
- Se guardar na pasta autorizada falhar, a letra já não se perde: cai
  para Download/MultiDownload/audio. Um `.lrc` antigo com o mesmo nome é
  substituído (sem «(1)») e o nome final é verificado/renomeado para
  terminar mesmo em `.lrc` (nunca `.lrc.txt`).
- Preferência da letra: automática original primeiro, como pedido.

## v2.29 — letra do LRCLIB ligada de verdade (2026-12-20)

- A v2.28 anunciava a segunda fonte de letras mas o LRCLIB não tinha
  ficado ligado no código; só a letra do YouTube era tentada, e quando
  o YouTube recusava com 429 a letra não vinha. Agora, em paralelo com
  o download, a app pesquisa a letra sincronizada no LRCLIB
  (lrclib.net) pelo artista/faixa dos metadados ou pelo título limpo
  (sem «Official Video», «[HD]» etc.) e só aceita um resultado com
  duração próxima da música, para não guardar a letra de outra versão.
- Preferência mantém-se: letra original do YouTube primeiro; LRCLIB só
  quando o YouTube não dá. O pedido ao YouTube já não se repete no
  «A guardar» (era outra espera longa para o mesmo 429), e letras
  temporárias de downloads anteriores são limpas no arranque.
- README corrigido: o versionCode estava errado (67).

- Ajuste (mesma versão): sufixo -AAAAMMDDHHMMSS quando o título é só «Facebook» passa também para o título nos Recentes e já não exige host facebook.com/fb.watch (falhava na rota alternativa fbcdn).
