set -x
adb logcat -c
adb logcat -v time MultiDownloader:V TesteRede:V AndroidRuntime:E '*:S' > out/logcat.txt &
sh ./gradlew app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.sergio.multidownload.RedeTest#t1_nativo --stacktrace; R=$?
adb pull /sdcard/Download/teste out/ || true
python3 - <<'P'
import collections,os
t=collections.Counter()
for l in open('out/server.log'):
    p=l.split(); t[p[2]]+=int(p[4].split('/')[0])
for f,n in t.items():
    s=os.path.getsize('www/'+f); print(f'SERVIDO {f}: {n} de {s} = {n/s:.3f}')
P
grep -E 'Aguardando|REDE|FIM' out/logcat.txt | cut -c1-160
awk '{split($5,q,"/"); print "PEDIDO",$0,(q[1]<q[2]?"CORTADO":"")}' out/server.log
set +x
for f in $(find out -name '*.png'); do
  n=$(basename $f .png); ffmpeg -v error -y -i $f -vf scale=540:-2 -q:v 5 $n.jpg
  base64 -w 3000 $n.jpg | sed "s/^/IMG:$n:/"
done
exit $R
