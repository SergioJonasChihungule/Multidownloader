set -x
adb logcat -c
adb logcat -v time MultiDownloader:V TesteRede:V AndroidRuntime:E '*:S' > out/logcat.txt &
sh ./gradlew app:connectedDebugAndroidTest --stacktrace; R=$?
adb pull /sdcard/Download/teste out/ || true
python3 - <<'P'
import collections,os
t=collections.Counter()
for l in open('out/server.log'):
    p=l.split(); t[p[2]]+=int(p[4].split('/')[0])
for f,n in t.items():
    s=os.path.getsize('www/'+f); print(f'SERVIDO {f}: {n} de {s} = {n/s:.3f}')
P
cat out/logcat.txt | tail -150
exit $R
