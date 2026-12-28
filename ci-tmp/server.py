import http.server,os,re,socket,socketserver,sys,threading,time
D=sys.argv[1]; LOG=open(sys.argv[2],'a',buffering=1); RATE=250_000
class H(http.server.BaseHTTPRequestHandler):
    protocol_version='HTTP/1.1'
    def log_message(s,*a): pass
    def do_HEAD(s): s.go(False)
    def do_GET(s): s.go(True)
    def go(s,body):
        f=os.path.join(D,os.path.basename(s.path.split('?')[0]))
        if not os.path.isfile(f):
            s.send_response(404); s.send_header('Content-Length','0'); s.end_headers(); return
        size=os.path.getsize(f); a,b=0,size-1
        m=re.match(r'bytes=(\d+)-(\d*)',s.headers.get('Range',''))
        if m:
            a=int(m[1]); b=min(b,int(m[2])) if m[2] else b
            if a>=size: s.send_response(416); s.send_header('Content-Length','0'); s.end_headers(); return
        s.send_response(206 if m else 200)
        s.send_header('Content-Type','video/mp4'); s.send_header('Accept-Ranges','bytes')
        s.send_header('Content-Length',str(b-a+1))
        if m: s.send_header('Content-Range',f'bytes {a}-{b}/{size}')
        s.end_headers(); sent=0; t=time.time()
        if body:
            s.connection.setsockopt(socket.SOL_SOCKET,socket.SO_SNDBUF,32768); s.connection.settimeout(60)
            try:
                with open(f,'rb') as fh:
                    fh.seek(a)
                    while sent<b-a+1:
                        d=fh.read(min(16384,b-a+1-sent)); s.wfile.write(d); sent+=len(d); time.sleep(len(d)/RATE)
            except Exception as e: s.close_connection=True
        LOG.write(f'{t:.1f} {time.time():.1f} {os.path.basename(f)} {a} {sent}/{b-a+1}\n')
class S(socketserver.ThreadingMixIn,http.server.HTTPServer): daemon_threads=True; request_queue_size=64
S(('0.0.0.0',8000),H).serve_forever()
