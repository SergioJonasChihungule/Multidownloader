# Regras do R8 (so na versao release): retira codigo que nao e usado.

# Nao trocar nomes: os relatorios de erro e o registo da app mostram
# classes e linhas, e o ganho de os encurtar seria pequeno.
-dontobfuscate

# So retirar, sem reescrever o codigo que fica: mantem os numeros de
# linha certos e o comportamento igual ao da versao de debug.
-dontoptimize

-keepattributes SourceFile,LineNumberTable,Signature,InnerClasses,EnclosingMethod,*Annotation*

# Motor yt-dlp/FFmpeg: a biblioteca nao traz regras proprias, e a app
# le por reflexao o mapa privado idProcessMap para pausar downloads.
-keep class com.yausername.** { *; }

# O commons-compress (abre o Python e o FFmpeg no primeiro arranque)
# cria os campos extra do ZIP por reflexao.
-keep class * implements org.apache.commons.compress.archivers.zip.ZipExtraField { <init>(); *; }
-dontwarn org.apache.commons.compress.**

# O Jackson, usado pelo motor para se atualizar, le por reflexao as
# anotacoes e os valores das suas enumeracoes.
-keep class com.fasterxml.jackson.annotation.** { *; }
-keepclassmembers enum com.fasterxml.jackson.** { *; }
-dontwarn com.fasterxml.jackson.databind.ext.**

# Funcoes chamadas pelo JavaScript das pre-visualizacoes.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
