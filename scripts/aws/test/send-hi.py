import hmac, hashlib, json, sys, time, urllib.request
secret=sys.argv[1].encode(); wrong=len(sys.argv)>2
time.sleep(8)
payload={"object":"whatsapp_business_account","entry":[{"id":"987654321098765","changes":[{"field":"messages","value":{"messaging_product":"whatsapp","metadata":{"display_phone_number":"15550100000","phone_number_id":"123456789012345"},"contacts":[{"profile":{"name":"Mohamed"},"wa_id":"919800000001"}],"messages":[{"from":"919800000001","id":"wamid.IN%d"%int(time.time()),"timestamp":str(int(time.time())),"type":"text","text":{"body":"Hi"}}]}}]}]}
body=json.dumps(payload).encode()
sig='sha256='+hmac.new(b'wrong' if wrong else secret, body, hashlib.sha256).hexdigest()
req=urllib.request.Request('http://localhost:8080/api/whatsapp/webhook',data=body,headers={'Content-Type':'application/json','X-Hub-Signature-256':sig})
try: print('webhook ->',urllib.request.urlopen(req).status)
except Exception as e: print('webhook ->',e)
