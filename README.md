# MultiDownloader — app Android versátil

App Android (Java) para guardar vídeos no telemóvel a partir de um link.
Motor de download: yt-dlp embutido (youtubedl-android + FFmpeg), com
navegador interno para usar a sessão do utilizador.

## O que faz

- Em português e em inglês. Os textos em inglês estão em `res/values` e os
  portugueses em `res/values-pt`: um texto novo entra nos dois. O estado de
  cada download grava-se em português e traduz-se só ao mostrar
  (`utils/Lang` e `utils/StoredText`).
- **Definições** na roda dentada do Início: idioma, tema, formato e
  qualidade preferidos, só por Wi-Fi, legendas, letras e permissões.
- Pesquisa vídeos do YouTube no ecrã **Início** e mostra-os numa lista ao
  estilo do YouTube, cada um com o botão **Descarregar**.
- **Identificar música** (no Início e no separador Música): ouve um trecho
  pelo microfone, até 18 segundos, e mostra título, artista, álbum e capa;
  «Ouvir e baixar» toca o vídeo num diálogo, com Fechar e Baixar.
  «Escutar neste telemóvel» ouve antes o som do próprio telemóvel. O
  mosaico das definições rápidas (adiciona-se nas Definições da app) ouve
  também o som das outras apps e responde numa notificação. Usa o
  serviço do Shazam sem chave (não é uma API pública, pode deixar de responder); só recebe a
  impressão digital do som, nunca a gravação.
  As reconhecidas ficam guardadas no telemóvel (botão do relógio).
- O mesmo campo aceita um link; um link de vídeo copiado aparece como sugestão
  (autocomplete) por baixo do campo, com as pesquisas recentes e as sugestões
  do YouTube (desligam-se nas Definições).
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
  `FLAG_SECURE`: captura permitida como fora do Cofre). Os áudios abrem no
  reprodutor de música. Não abre app exterior para reproduzir;
  partilhar continua pelo diálogo do sistema.
- Nos **Recentes**:
  **janela flutuante** (picture-in-picture) nos vídeos, pelo botão do leitor
  ou ao sair da app com o vídeo a tocar, nunca no Cofre; e **Copiar
  detalhes** num download falhado, com o relatório do erro sem cookies nem
  links assinados.
- **Playlists** do YouTube e do YouTube Music: o link de uma playlist (ou de
  um vídeo aberto dentro dela) mostra até 200 vídeos para escolher, com um
  formato para todos. Entram na fila e cada um só procura os metadados
  quando chega a sua vez.
- **Legendas nos vídeos descarregados**, dentro do ficheiro, quando o site
  as tem: sempre a língua original e, só na falta dela, a língua da app (sem
  as traduções automáticas do YouTube). Também nos trechos; não nos diretos. Se não der
  para as juntar, fica um `.srt` com o nome do vídeo ao lado.
- **Reprodutor de música** próprio, separado do leitor de vídeo (separador
  **Música**): biblioteca com todas as músicas do telemóvel (músicas,
  listas, álbuns, artistas, pastas; procura e ordenação) e o separador
  **Online**, que toca os resultados da pesquisa em fila. Continua a tocar
  com a app em segundo plano e o ecrã desligado, com controlos na
  notificação, no ecrã bloqueado e nos auriculares; pausa em chamadas e ao
  tirar os auriculares. Ecrã «A tocar» no tema da app com capa, letra
  sincronizada, fila reordenável, aleatório, repetir, equalizador,
  temporizador, velocidade e transição suave (as duas músicas
  sobrepõem-se durante o tempo escolhido). Favoritas,
  edição do título, artista e capa (MP3 e M4A, `services/TagEditor`),
  listas próprias, mais tocadas e tocadas há pouco. Toque longo para
  escolher várias. Ao reabrir a app, a
  fila volta ao mesmo sítio.
- **Reprodutor do telemóvel**: aparece em «Abrir com» para qualquer áudio ou
  vídeo aberto noutra app e pode ser escolhido como predefinido
  (`ui/OpenMediaActivity`).
- **Vídeo**: todos os vídeos do telemóvel (todos, por acabar, pastas; grelha
  de 1 a 7 colunas com dois dedos, ou lista; procura, ordenação e escolha
  de vários), sem os do Cofre. O último vídeo visto fica destacado. Leitor próprio
  (ExoPlayer) que retoma onde cada vídeo ficou, com legendas embutidas ou de
  ficheiro (.srt/.vtt/.ass), escolha da faixa de áudio, 0,25–4×, zoom com
  dois dedos, repetição de um trecho, imagem a imagem, imagem do sítio ao
  arrastar a barra, volume até 200%, captura para `MultiDownloader/capturas`,
  temporizador, só o som em segundo plano e janela flutuante. Legendas em
  imagem (Blu-ray/DVD) não são suportadas.
- Guarda na raiz do armazenamento interno:
  **/storage/emulated/0/MultiDownloader/vídeo**,
  **/storage/emulated/0/MultiDownloader/audio** (com a letra `.lrc` ao lado) e
  **/storage/emulated/0/MultiDownloader/status** (estados do WhatsApp), com
  escrita direta (permissão de todo o armazenamento) e MediaScanner para
  aparecer na galeria.
- **Limpeza** (no ecrã Mais): cache da app, lixo do telemóvel, temporários,
  instaladores APK, duplicados (o conteúdo inteiro é comparado antes de apagar) e ficheiros com
  mais de 100 MB, pelo índice do Android; apaga só os escolhidos. `cleanup/VaultGuard` deixa de fora
  a pasta `.private` e os ficheiros do Cofre, ao procurar e ao apagar.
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

### Versão release (mais pequena)

```bash
./gradlew app:assembleRelease
```

O APK fica em `app/build/outputs/apk/release/app-release.apk`. No IDE,
escolhe a variante `release` em vez de `debug`. O R8 retira o código e os
recursos que a app não usa (cerca de 11 MB a menos); as exceções estão em
`app/proguard-rules.pro`. Código novo que use reflexão pode precisar de
uma regra aí.

Sem mais nada, a release é assinada com a chave de debug do IDE, a mesma
da versão de debug, e instala por cima dela mantendo os dados. Para usar
uma chave própria (por exemplo, para publicar), cria
`app/assinatura.properties`, que o Git ignora:

```properties
ficheiro=/caminho/para/a/chave.jks
nome=nome-da-chave
palavraPasse=...
palavraPasseChave=...
```

Com outra chave, o Android obriga a desinstalar a app antes, o que apaga
o histórico e as definições. Guarda uma cópia da chave: sem ela não é
possível atualizar a app instalada.

- `applicationId`: `com.sergio.multidownload`
- `minSdk`: 33 · `targetSdk`/`compileSdk`: 36
- Versão: 1.0.61 (versionCode 225)

O histórico de versões e correções está em [CHANGELOG.md](CHANGELOG.md).

## Testes

```bash
./gradlew app:testDebugUnitTest
```

O GitHub Actions compila o APK de debug e corre os testes em cada push.

## Estrutura

```text
app/src/main/java/com/sergio/multidownload/
  ui/          MainActivity, ShareActivity e controladores (ficheiros pequenos)
    browser/   navegador interno    clip/     trecho (leitor/timeline)
    download/  diálogo de opções    home/     ecrã inicial
    music/     biblioteca/leitor    nav/      barra inferior
    player/    leitor do Cofre      recents/  Recentes
    status/    Status Saver         vault/    Cofre (lista/picker/PIN/ações)
    identify/  diálogo de identificar músicas
    video/     aba Vídeo e o seu leitor
    cleanup/   ecrã de limpeza
  download/    YtDlpService (fachada) + motor/fila/metadados/tamanhos/nativo
  services/    runtime yt-dlp, cookies, PIN/chave do Cofre, tags de áudio
  utils/       formatação, ficheiros, URLs, cripto do Cofre, progresso
  models/      DownloadJob e callbacks
  data/        DownloadStore, limpeza de órfãos
    models/    modelos do Cofre e das tags MP4
  cleanup/     procura do que se pode apagar, sem o Cofre
  recognize/   identificar músicas (microfone, impressão digital, serviço)
  music/       MusicService (Media3), biblioteca, listas, letra, equalizador
  video/       vídeos do telemóvel, legendas, onde cada um ficou
  crash/       erros que fecham a app, em MultiDownloader/log/error
  lyrics/      LyricsManager (letra .lrc: legendas originais + LRCLIB)
app/src/main/AndroidManifest.xml
app/src/main/res/layout/   Layouts XML (activity_main, panel_browser,
                           panel_recents, item_download, item_platform)
app/src/main/res/values/   strings.xml, colors.xml (claro), styles.xml
app/src/main/res/values-night/  colors.xml e styles.xml (escuro)
app/src/main/res/drawable/ Cartões, botões e FAB
```

## Licença

[GPL-3.0](LICENSE). O motor youtubedl-android, incluído na app, usa a mesma licença.
