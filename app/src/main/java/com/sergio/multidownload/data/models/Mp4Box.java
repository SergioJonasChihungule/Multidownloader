package com.sergio.multidownload.data.models;

/** Caixa (atom) MP4 dentro de um array pai. Extraido de
 *  AudioTagger sem mudar comportamento. */
public final class Mp4Box {
    public final int start; // dentro do array pai
    public final int size;  // total, com cabecalho
    public final int header;
    public final String type;

    public Mp4Box(int start, int size, int header, String type) {
        this.start = start;
        this.size = size;
        this.header = header;
        this.type = type;
    }
}
