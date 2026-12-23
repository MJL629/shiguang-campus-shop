# coding: utf-8
"""AI-assisted real HTTP/MySQL smoke test. Uses fictional test identities, never external email delivery."""
from pathlib import Path
from email import policy
from email.parser import BytesParser
import http.cookiejar, json, time, urllib.error, urllib.request, uuid
ROOT=Path(__file__).resolve().parents[1]
BASE='http://127.0.0.1:18080/api'
checks=[]
class Client:
    def __init__(self):
        self.opener=urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()));self.token=''
        self.session()
    def call(self,path,method='GET',body=None,status=200,headers=None,csrf=True):
        args={'method':method,'headers':{'Content-Type':'application/json',**(headers or {})}}
        if method!='GET' and csrf:args['headers']['X-XSRF-TOKEN']=self.token
        if body is not None:args['data']=json.dumps(body).encode()
        try:
            response=self.opener.open(urllib.request.Request(BASE+path,**args),timeout=15);code=response.status;raw=response.read()
        except urllib.error.HTTPError as error:code=error.code;raw=error.read()
        assert code==status,(path,method,code,status,raw[:300])
        return json.loads(raw) if raw else None
    def session(self):
        data=self.call('/auth/session');self.token=data['csrfToken'];return data
    def login(self,username,password):
        self.call('/auth/login','POST',{'username':username,'password':password});self.session()
def check(name):checks.append(name);print('PASS',name,flush=True)

def main():
    config=json.loads((ROOT/'.local/runtime.json').read_text())
    customer=Client();name='qa_'+uuid.uuid4().hex[:12]
    customer.call('/cart',status=401);check('anonymous cart rejected')
    customer.call('/auth/register','POST',{'username':name,'displayName':'QA Customer','email':name+'@example.test','password':'Qa-Only-Password-123'},status=403,csrf=False);check('CSRF required')
    customer.call('/auth/register','POST',{'username':name,'displayName':'QA Customer','email':name+'@example.test','password':'Qa-Only-Password-123'},status=201);customer.session();check('registration and session')
    customer.call('/admin/stats',status=403);check('admin role enforced')
    data=customer.call('/products?size=1');assert data['total']>=100 and len(data['items'])==1;check('rich catalog and pagination')
    assert customer.call('/products?keyword=%25')['total']==0;check('search wildcard escaping')
    before=customer.call('/products/1')['stock']
    customer.call('/products/1/views','POST',status=204)
    customer.call('/admin/customers',status=403)
    check('customer visit recorded and customer directory protected')
    customer.call('/cart','POST',{'productId':1,'quantity':2});cart=customer.call('/cart');assert cart['totalAmount']==56;check('cart amount from database')
    key=str(uuid.uuid4());address={'recipientName':'QA Customer','recipientEmail':name+'@example.test','recipientPhone':'13800000000','shippingAddress':'Fictional campus test address','totalAmount':0}
    order=customer.call('/orders','POST',address,headers={'Idempotency-Key':key});assert order['totalAmount']==56;check('client amount cannot change server amount')
    duplicate=customer.call('/orders','POST',address,headers={'Idempotency-Key':key});assert duplicate['id']==order['id'];check('checkout idempotency')
    assert customer.call('/products/1')['stock']==before-2;check('stock reserved once')
    stranger=Client();stranger.login('demo',config['customerPassword']);stranger.call('/orders/'+str(order['id']),status=404);check('cross-user order access rejected')
    admin=Client()
    admin.login('admin',config['adminPassword'])
    def profile():
        page=admin.call('/admin/customers?keyword='+name)
        assert page['total']==1
        return page['items'][0]
    c=profile()
    path='/admin/customers/'+str(c['id'])
    assert c['viewCount']==1 and admin.call(path+'/views')['items'][0]['productId']==1
    assert admin.call(path+'/purchases')['total']==0 and c['orderCount']==0
    check('detail view retained and pending purchase excluded')
    note={'serviceTag':'FOLLOW_UP','serviceNote':'验收测试，关注补货'}
    admin.call(path,'PUT',note,status=204)
    assert profile()['serviceNote']==note['serviceNote'] and 'serviceNote' not in customer.session()['user']
    check('admin note persisted and private')
    baseline=admin.call('/admin/stats')['summary']['revenue']
    url='/orders/'+str(order['id'])
    paid=customer.call(url+'/pay','POST')
    again=customer.call(url+'/pay','POST')
    assert paid['paymentReference'].startswith('DEMO-') and paid['paymentReference']==again['paymentReference']
    check('repeated simulated payment returns original receipt')
    stats=admin.call('/admin/stats')
    assert round(stats['summary']['revenue']-baseline,2)==56
    assert admin.call('/admin/stats?includeSamples=true')['summary']['totalOrders']>=stats['summary']['totalOrders']
    check('net sales increase by exactly one payment')
    line=admin.call(path+'/purchases')['items'][0]
    assert line['quantity']==2 and line['orderNumber']==order['orderNumber'] and profile()['paidTotal']==56
    check('paid customer history matches the order')
    tracking='DEMO-QA-'+str(order['id'])
    admin.call('/admin'+url+'/ship','POST',{'trackingNumber':tracking})
    check('admin shipment')
    customer.call(url+'/complete','POST')
    customer.call(url+'/complete','POST')
    completed=customer.call(url)
    assert completed['status']=='COMPLETED' and completed['completedAt']
    check('order history and receipt confirmation')
    expected={'PAID':paid['paymentReference'],'SHIPPED':tracking,'COMPLETED':'确认收货'}
    for attempt in range(55):
        messages=[m for m in admin.call('/admin/mail') if m['order_id']==order['id']]
        if len(messages)==3 and all(m['status']=='CAPTURED' for m in messages):break
        time.sleep(1)
    assert len(messages)==3 and {m['event_type'] for m in messages}==set(expected)
    assert all(m['status']=='CAPTURED' and expected[m['event_type']] in m['body'] for m in messages)
    check('one captured email per order event')
    # Read MIME files for this order only. An old message must not satisfy a new run.
    received=[]
    for file in (ROOT/'.local/mailbox').glob('*.eml'):
        mail=BytesParser(policy=policy.default).parsebytes(file.read_bytes())
        if order['orderNumber'] not in str(mail['Subject']):continue
        assert str(mail['To'])==address['recipientEmail']
        received.append(mail.get_body(preferencelist=('plain',)).get_content())
    assert len(received)==3 and all(any(token in body for body in received) for token in expected.values())
    check('three actual MIME files match recipient, order, receipt and tracking')
    customer.call('/cart','POST',{'productId':1,'quantity':1});cancel=customer.call('/orders','POST',address,headers={'Idempotency-Key':str(uuid.uuid4())})
    customer.call('/orders/'+str(cancel['id'])+'/cancel','POST');customer.call('/orders/'+str(cancel['id'])+'/cancel','POST');assert customer.call('/products/1')['stock']==before-2;check('cancellation restores stock exactly once')
    assert profile()['orderCount']==1 and admin.call(path+'/purchases')['total']==1
    check('cancelled order excluded from purchase history')
    customer.call('/auth/logout','POST',status=204);customer.session();customer.call('/cart',status=401);check('logout invalidates session')
    report={'checks':checks,'passed':len(checks),'baseUrl':BASE,'completedAt':time.strftime('%Y-%m-%d %H:%M:%S'),'mailMode':'LOCAL_CAPTURE','testUser':name,'testOrderId':order['id']}
    (ROOT/'.local/smoke-report.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
    print('All',len(checks),'HTTP/MySQL checks passed.',flush=True)
if __name__=='__main__':main()
