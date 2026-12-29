package com.sergio.multidownload.utils;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Traducao dos textos gravados com cada download (ver Lang). Um
 *  estado, uma fase ou um erro novo precisa de uma linha aqui. */
final class StoredText {
    private StoredText() { }

    /** Frases inteiras, onde quer que estejam no texto. */
    static final String[][] SENTENCES = {
            // Erros que o utilizador pode resolver.
            {"Falta deixares-me aceder aos ficheiros do telemóvel. "
                    + "Abre a app, autoriza e toca em Repetir.",
                    "I still need access to the files on your phone. "
                    + "Open the app, allow it and tap Retry."},
            {"O descarregador terminou sem produzir ficheiro. "
                    + "Tenta outra vez.",
                    "The downloader finished without producing a file. "
                    + "Try again."},
            {"Não foi possível obter este vídeo. Se for de uma rede "
                    + "social, abre no navegador da app, inicia sessão "
                    + "e tenta pelo botão amarelo.",
                    "Couldn't get this video. If it's from a social "
                    + "network, open it in the app's browser, sign in "
                    + "and try with the yellow button."},
            {"O YouTube recusou o download (403) e esta app ainda não "
                    + "tem sessão: abre o Mais, entra no YouTube e "
                    + "inicia sessão; depois usa Repetir.",
                    "YouTube refused the download (403) and this app "
                    + "isn't signed in yet: open More, go to YouTube "
                    + "and sign in; then use Retry."},
            {"O servidor recusou o download (403), mesmo depois de "
                    + "obter links novos. Tenta outra vez com Repetir; "
                    + "se continuar, abre o vídeo no navegador da app "
                    + "(Mais) e descarrega pelo botão amarelo.",
                    "The server refused the download (403), even after "
                    + "getting new links. Try again with Retry; if it "
                    + "continues, open the video in the app's browser "
                    + "(More) and download it with the yellow button."},
            {"A rede nao chegou ao Facebook, nem pela rota normal nem "
                    + "pela alternativa (hosts oficiais/graph/fbcdn). "
                    + "Confirma os dados moveis/Wi-Fi e tenta outra vez "
                    + "com Repetir; se a app oficial abre, partilha o "
                    + "video para esta app outra vez.",
                    "The network couldn't reach Facebook, by the normal "
                    + "route or the alternative one (official "
                    + "hosts/graph/fbcdn). Check your mobile data/Wi-Fi "
                    + "and try again with Retry; if the official app "
                    + "opens, share the video to this app again."},
            {"O servidor recusou retomar o download (416). Os parciais "
                    + "foram limpos: tenta outra vez com Repetir.",
                    "The server refused to resume the download (416). "
                    + "The partial files were cleared: try again with "
                    + "Retry."},
            {"O descarregador fechou o ficheiro a meio da gravação. "
                    + "Tenta outra vez com Repetir; se voltar a "
                    + "acontecer, confirma o espaço livre no telemóvel.",
                    "The downloader closed the file while saving it. "
                    + "Try again with Retry; if it happens again, check "
                    + "the free space on your phone."},
            {"O Facebook não entregou os segmentos deste trecho do "
                    + "direto. Tenta outra vez com Repetir ou escolhe "
                    + "um trecho mais recente.",
                    "Facebook didn't deliver the segments for this clip "
                    + "of the live stream. Try again with Retry or "
                    + "choose a more recent clip."},
            {"O Facebook deixou de enviar dados deste trecho. Tenta "
                    + "outra vez com Repetir.",
                    "Facebook stopped sending data for this clip. Try "
                    + "again with Retry."},
            {"Interrompido (a app fechou a meio). Prime Repetir no "
                    + "menu.",
                    "Interrupted (the app closed midway). Press Retry in "
                    + "the menu."},
            {"Preciso que me deixes aceder aos ficheiros do telemóvel "
                    + "para poder guardar.",
                    "I need you to let me access the files on your phone "
                    + "to be able to save."},
            {"O ficheiro descarregado não está disponível para guardar. "
                    + "Tenta outra vez.",
                    "The downloaded file isn't available to save. Try "
                    + "again."},
            {"Verifica o espaço livre e tenta outra vez.",
                    "Check the free space and try again."},
            {"Não consegui criar a pasta ", "Couldn't create the folder "},
            {"Não consegui concluir a gravação em ",
                    "Couldn't finish saving to "},
            {"Não consegui guardar o ficheiro em ",
                    "Couldn't save the file to "},
            {"Cópia incompleta para ", "Incomplete copy to "},
            {"O servidor devolveu um ficheiro vazio.",
                    "The server returned an empty file."},
            {"O ficheiro recebido não é um MP4 válido.",
                    "The received file isn't a valid MP4."},
            {"O vídeo guardado não tinha duração válida e foi removido.",
                    "The saved video had no valid duration and was "
                    + "removed."},
            {" ao abrir a página.", " when opening the page."},
            {" ao descarregar o vídeo.", " when downloading the video."},
            {"Tenta outra vez.", "Try again."},
            // Titulos das notificacoes.
            {"Não consegui guardar o vídeo", "Couldn't save the video"},
            {"Vídeo guardado", "Video saved"},
            {"Áudio guardado", "Audio saved"},
            // Fases do «A preparar».
            {"A tentar outra rota do Facebook",
                    "Trying another Facebook route"},
            {"A tentar sem cookies", "Trying without cookies"},
            {"Aguardando pela ligação Wi-Fi", "Waiting for Wi-Fi"},
            {"Aguardando pela ligação", "Waiting for connection"},
            {"à espera de ligação", "waiting for connection"},
            {"à espera dos dados", "waiting for the data"},
            {"a abrir pelo diálogo", "opening from the dialog"},
            {"a atualizar dados", "updating data"},
            {"a arrancar", "starting"},
            {"a escolher segmentos", "choosing segments"},
            {"a iniciar reserva", "starting the fallback"},
            {"a ligar aos segmentos", "connecting to the segments"},
            {"a obter dados da live", "getting the live stream data"},
            {"a pedir manifesto", "requesting the manifest"},
            {"a pedir playlist", "requesting the playlist"},
            {"a repetir ligação", "reconnecting"},
            {"a repetir manifesto", "requesting the manifest again"},
            {"a tentar outra rota", "trying another route"},
            {"a tentar segmentos", "trying segments"},
            {"manifesto guardado", "saved manifest"},
            {"segmentos do diálogo", "segments from the dialog"},
            {"a obter tamanho", "getting size"},
            // Erros tecnicos.
            {"nao encontrado", "not found"},
            {"demorou demais", "took too long"},
            {"ffmpeg mp3 sem ficheiro", "ffmpeg produced no MP3 file"},
            {"corte do trecho sem ficheiro", "cutting the clip "
                    + "produced no file"},
            {"sem faixa para cortar o trecho", "no track to cut the "
                    + "clip from"},
            {"sem faixas para mux", "no tracks to join"},
            {"download nativo sem progresso", "the download made no "
                    + "progress"},
            {"ficheiro nativo pequeno", "the downloaded file is too "
                    + "small"},
            {"segmentos nao fecharam o tamanho da faixa",
                    "the segments don't add up to the track size"},
            {"segmento sem progresso", "segment made no progress"},
            {"ffmpeg falhou", "ffmpeg failed"},
            {"ffmpeg live falhou", "ffmpeg live failed"},
            {"ffmpeg live DASH falhou", "ffmpeg live DASH failed"},
    };

    /** Inicio de cada parte separada por « · ». */
    private static final String[][] WORDS = {
            {"A preparar", "Preparing"},
            {"A descarregar", "Downloading"},
            {"A converter", "Converting"},
            {"A guardar", "Saving"},
            {"Pendente", "Pending"},
            {"Pausado", "Paused"},
            {"Guardado", "Saved"},
            {"Falhou", "Failed"},
            {"Cancelado", "Cancelled"},
            {"Vídeo", "Video"},
            {"Áudio", "Audio"},
            {"trecho", "clip"},
    };

    private static final Pattern LEFT =
            Pattern.compile("^faltam (~.+)$");
    private static final Pattern COMMA = Pattern.compile(
            "(\\d+),(\\d{1,2})(?= (?:[KMG]B|/))");
    private static final Pattern POINT = Pattern.compile(
            "(\\d+)\\.(\\d{1,2})(?= (?:[KMG]B|/))");

    static String toEnglish(String text) {
        for (String[] pair : ordered()) {
            text = text.replace(pair[0], pair[1]);
        }
        String[] parts = text.split(" · ", -1);
        for (int i = 0; i < parts.length; i++) {
            parts[i] = word(parts[i]);
        }
        return COMMA.matcher(String.join(" · ", parts))
                .replaceAll("$1.$2");
    }

    /** So os numeros: gravados com a app em ingles. */
    static String toPortuguese(String text) {
        return POINT.matcher(text).replaceAll("$1,$2");
    }

    private static String word(String part) {
        Matcher left = LEFT.matcher(part);
        if (left.matches()) return left.group(1) + " left";
        for (String[] pair : WORDS) {
            if (!part.startsWith(pair[0])) continue;
            String rest = part.substring(pair[0].length());
            if (rest.isEmpty()
                    || !Character.isLetter(rest.charAt(0))) {
                return pair[1] + rest;
            }
        }
        return part;
    }

    /** As mais compridas primeiro: uma curta pode ser um pedaco
     *  de outra. */
    private static List<String[]> sorted;

    private static synchronized List<String[]> ordered() {
        if (sorted == null) {
            sorted = new ArrayList<>(List.of(SENTENCES));
            sorted.sort((a, b) -> b[0].length() - a[0].length());
        }
        return sorted;
    }
}
