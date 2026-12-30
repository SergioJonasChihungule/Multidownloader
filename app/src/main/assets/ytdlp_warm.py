# Corre o yt-dlp como sempre, mas ja carregado: tudo o que nao depende
# do link faz-se antes de os argumentos chegarem (uma linha JSON no
# stdin). Uso: python -c <isto> <caminho do yt-dlp>
import os
import sys

UNUSABLE = 97  # YtDlpWarm.UNUSABLE


def asked():
    # Pedido ja a espera: nao o atrasar com mais preparacao.
    import select
    return bool(select.select([0], [], [], 0)[0])


try:
    sys.argv = [sys.argv[1]]
    sys.path.insert(0, sys.argv[0])
    import importlib
    import json
    import yt_dlp
    import yt_dlp.networking._urllib
    from yt_dlp.extractor import gen_extractor_classes

    if not asked():
        with yt_dlp.YoutubeDL({'quiet': True, 'cachedir': False}):
            pass
        # O primeiro teste de cada site compila a sua expressao.
        for site in gen_extractor_classes():
            if asked():
                break
            try:
                site.suitable('https://warm.invalid/')
            except Exception:
                pass
        for name in ('facebook', 'tiktok', 'instagram', 'twitter',
                     'generic', 'youtube'):
            if asked():
                break
            try:
                importlib.import_module('yt_dlp.extractor.' + name)
            except Exception:
                pass
    line = sys.stdin.buffer.readline()
    if not line:
        os._exit(0)  # App fechada ou processo dispensado.
    args = json.loads(line)
except BaseException:
    os._exit(UNUSABLE)

code = 0
try:
    yt_dlp.main(args)
except SystemExit as stop:
    code = stop.code
    if code is not None and not isinstance(code, int):
        print(code, file=sys.stderr)
        code = 1
except BaseException:
    import traceback
    traceback.print_exc()
    code = 1
try:
    sys.stdout.flush()
    sys.stderr.flush()
finally:
    # Sem a arrumacao do Python, que so atrasava a resposta.
    os._exit(code or 0)
