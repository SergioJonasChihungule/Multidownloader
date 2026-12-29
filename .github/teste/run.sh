set -x
F="-y -loglevel error"
ffmpeg $F -f lavfi -i testsrc2=size=1280x720:rate=30:duration=40 -f lavfi -i sine=440:duration=40 -f lavfi -i sine=880:duration=40 -i .github/teste/fr.srt -map 0 -map 1 -map 2 -map 3 -c:v libx264 -pix_fmt yuv420p -g 60 -c:a aac -c:s srt -metadata:s:a:0 language=por -metadata:s:a:1 language=eng -metadata:s:s:0 language=fre Viagem.mkv
ffmpeg $F -f lavfi -i testsrc=size=720x1280:rate=30:duration=30 -f lavfi -i sine=300:duration=30 -c:v libx264 -pix_fmt yuv420p -c:a aac Retrato.mp4
ffmpeg $F -f lavfi -i smptebars=size=640x360:rate=30:duration=4 -c:v libx264 -pix_fmt yuv420p Curto.mp4
ffmpeg $F -f lavfi -i mandelbrot=size=1920x1080:rate=30 -t 12 -c:v libx264 -pix_fmt yuv420p "Não há como este vídeo com um título muito comprido.mp4"
ffmpeg $F -f lavfi -i testsrc=size=320x180:rate=15:duration=40 -f lavfi -i sine=300:duration=40 -c:v libx264 -pix_fmt yuv420p -c:a aac Leve.mp4
printf '1\n00:00:01,000 --> 00:00:39,000\nN\xe3o h\xe1 liga\xe7\xe3o\n' > Viagem.srt
printf 'WEBVTT\n\n00:01.000 --> 00:39.000\nOutra legenda\n' > extra.vtt
S="-f lavfi -i testsrc2=size=1280x676:rate=25:duration=60 -f lavfi -i sine=440:duration=60 -c:v libx264 -g 50 -pix_fmt yuv420p -c:a aac"
ffmpeg $F $S -movflags frag_keyframe+empty_moov+default_base_moof "Fragmentos A.mp4"
ffmpeg $F $S -movflags empty_moov -frag_duration 700000 "Fragmentos B.mp4"
adb shell mkdir -p /sdcard/Movies /sdcard/DCIM/Camera /sdcard/Download
adb push Viagem.mkv Viagem.srt "Não há como este vídeo com um título muito comprido.mp4" /sdcard/Movies/
adb push Fragmentos*.mp4 /sdcard/Download/
adb push Retrato.mp4 Curto.mp4 Leve.mp4 /sdcard/DCIM/Camera/; adb push extra.vtt /sdcard/Download/
adb shell content call --uri content://media/ --method scan_volume --arg external_primary
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell appops set com.sergio.multidownload MANAGE_EXTERNAL_STORAGE allow
adb shell cmd locale set-app-locales com.sergio.multidownload --user current --locales pt-PT
adb shell pm grant com.sergio.multidownload android.permission.RECORD_AUDIO
adb shell settings put global window_animation_scale 0
adb shell settings put global hide_error_dialogs 1
adb shell am force-stop com.google.android.apps.nexuslauncher
adb logcat -c
adb shell am instrument -w -e class com.sergio.multidownload.ui.video.PlayerDeviceTest#$1 com.sergio.multidownload.test/androidx.test.runner.AndroidJUnitRunner | tee result.txt
adb logcat -b all -d > logcat.txt
adb pull /sdcard/shots shots
set +x
grep -E 'Config changes|elaunch|wm_relaunch|wm_destroy|configurationChanged|wm_on_' logcat.txt | grep -i multidown | tail -40
grep -E "MultiDownloader|ExoPlayer|MediaCodec|AudioTrack|AndroidRuntime|Config changes|elaunch|wm_" logcat.txt | tail -80
for f in shots/*; do ffmpeg $F -i "$f" -vf scale=400:-2 -q:v 6 /tmp/x.jpg < /dev/null; echo "IMG $(basename "$f" | tr ' ' _)"; base64 -w0 /tmp/x.jpg; echo; done
grep -q "^OK" result.txt
