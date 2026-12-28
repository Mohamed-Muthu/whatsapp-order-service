import json, os, sys
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.parse import urlparse
TOKEN='EAA'+'x'*180; APP='100000000000001'; SECRET='0123456789abcdef0123456789abcdef'; PHONE='123456789012345'; WABA='987654321098765'
state={'subscribed':False}
APPURL=os.environ['APPURL']
class H(BaseHTTPRequestHandler):
    protocol_version='HTTP/1.1'
    def log_message(self,*a): pass
    def send(self,code,obj):
        b=json.dumps(obj).encode(); self.send_response(code); self.send_header('Content-Type','application/json'); self.send_header('Content-Length',str(len(b))); self.end_headers(); self.wfile.write(b)
    def auth(self): return self.headers.get('Authorization','').removeprefix('Bearer ')
    def bad(self): self.send(401,{"error":{"message":"Error validating access token: Session has expired on Tuesday."}})
    def do_GET(self):
        p=urlparse(self.path).path.strip('/').split('/'); mode=open('/tmp/m21/mode').read().strip() if os.path.exists('/tmp/m21/mode') else ''
        if p==[PHONE]: return self.send(200,{"display_phone_number":"+1 555-010-0000","verified_name":"Test Number"}) if self.auth()==TOKEN and mode!='expired' else self.bad()
        if p==[APP]: return self.send(200,{"name":"Order Service App"}) if self.auth()==APP+'|'+SECRET else self.send(400,{"error":{"message":"Invalid OAuth access token signature."}})
        if p==[APP,'subscriptions']:
            if self.auth()!=APP+'|'+SECRET: return self.bad()
            cb=APPURL+'/api/whatsapp/webhook' if mode!='wrongurl' else 'https://old.example.com/hook'
            return self.send(200,{"data":[{"object":"whatsapp_business_account","callback_url":cb,"active":True,"fields":[{"name":"messages","version":"v26.0"}]}]})
        if p==[WABA,'subscribed_apps']:
            if self.auth()!=TOKEN: return self.bad()
            return self.send(200,{"data":[{"whatsapp_business_api_data":{"id":APP,"name":"Order Service App"}}] if state['subscribed'] else []})
        self.send(404,{"error":{"message":"unknown "+self.path}})
    def do_POST(self):
        p=urlparse(self.path).path.strip('/').split('/'); n=self.headers.get('Content-Length')
        if n: body=self.rfile.read(int(n))
        else:
            body=b''
            while True:
                size=int(self.rfile.readline().strip(),16)
                if size==0: self.rfile.readline(); break
                body+=self.rfile.read(size); self.rfile.readline()
        if p==[WABA,'subscribed_apps'] and self.auth()==TOKEN: state['subscribed']=True; return self.send(200,{"success":True})
        if p==[PHONE,'messages'] and self.auth()==TOKEN:
            open('/tmp/m21/sent.jsonl','a').write(body.decode()+'\n'); return self.send(200,{"messages":[{"id":"wamid.OUT1"}]})
        self.send(401,{"error":{"message":"no"}})
HTTPServer(('127.0.0.1',9999),H).serve_forever()
