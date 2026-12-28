#!/usr/bin/env python3
import sys, json, os
S='/tmp/fakeaws/state.json'
st=json.load(open(S)) if os.path.exists(S) else {"sgs":{}, "secret":None, "db":None, "cache":None}
a=sys.argv[1:]
open('/tmp/fakeaws/log','a').write(json.dumps(a)+'\n')
import re
def bad(m): sys.stderr.write('FAKE AWS REJECTED: '+m+' in '+json.dumps(a)+'\n'); sys.exit(252)
for i,x in enumerate(a):
    if 'System.' in x: bad('object text '+x)
    prev=a[i-1] if i else ''
    if prev=='--filters' or (prev.startswith('Name=') and x.startswith('Name=')):
        if not re.fullmatch(r'(Name=[\w:-]+,Values=[^,]+(,[^,]+)*|Key=\w+,Values=[\w-]+)', x): bad('filter '+x)
    if prev=='--tags' and not re.fullmatch(r'Key=\w+,Value=[\w-]+', x): bad('tag '+x)
    if prev=='--cache-usage-limits' and x!='DataStorage={Maximum=1,Unit=GB},ECPUPerSecond={Maximum=1000}': bad('limits '+x)
    if prev=='--subnet-ids':
        rest=a[i:]; n=0
        for r in rest:
            if r.startswith('subnet-'): n+=1
            else: break
        if (a[1]=='create-serverless-cache' and n!=2) or n<1: bad('subnet ids')
    if x.startswith('Values=') or x.startswith('Value='): bad('split value '+x)
def opt(n):
    if n in a: return a[a.index(n)+1]
def save(): json.dump(st,open(S,'w'))
def out(o): print(json.dumps(o)); save(); sys.exit(0)
def fail(m): sys.stderr.write(m+'\n'); save(); sys.exit(254)
filt=[x for x in a if x.startswith('Name=')]
s,c=a[0],a[1]
if s=='sts': out({"Account":"123456789012","Arn":"arn:aws:sts::123456789012:assumed-role/x/shop"})
if s=='ec2':
    if c=='describe-vpcs': out({"Vpcs":[{"VpcId":"vpc-1"}]})
    if c=='describe-subnets': out({"Subnets":[{"SubnetId":"subnet-c","AvailabilityZone":"ap-south-1c"},{"SubnetId":"subnet-a","AvailabilityZone":"ap-south-1a"},{"SubnetId":"subnet-b","AvailabilityZone":"ap-south-1b"}]})
    if c=='describe-security-groups':
        name=[f for f in filt if f.startswith('Name=group-name')][0].split('Values=')[1]
        g=st['sgs'].get(name); out({"SecurityGroups":[g] if g else []})
    if c=='create-security-group':
        n=opt('--group-name'); gid='sg-'+n; st['sgs'][n]={"GroupId":gid,"GroupName":n,"IpPermissions":[]}; out({"GroupId":gid})
    if c=='authorize-security-group-ingress':
        for g in st['sgs'].values():
            if g['GroupId']==opt('--group-id'): g['IpPermissions'].append({"FromPort":int(opt('--port')),"src":opt('--source-group')})
        out({"Return":True})
    if c=='delete-security-group':
        if opt('--group-id')=='sg-order-link-sg' and st.get('link'): fail('DependencyViolation')
        st['sgs']={k:v for k,v in st['sgs'].items() if v['GroupId']!=opt('--group-id')}; out({})
if s=='secretsmanager':
    if c=='get-random-password':
        import random,string; print(''.join(random.choice(string.ascii_letters+string.digits) for _ in range(int(opt('--password-length'))))); sys.exit(0)
    if c in('describe-secret','get-secret-value'):
        if not st['secret']: fail('ResourceNotFoundException')
        out({"Name":"order-service/app","ARN":"arn:aws:secretsmanager:ap-south-1:123456789012:secret:order-service/app-AbCdEf","SecretString":st['secret']})
    if c in('create-secret','put-secret-value'):
        p=opt('--secret-string'); assert p.startswith('file://'); st['secret']=open(p[7:]).read(); json.loads(st['secret']); out({})
    if c=='delete-secret': st['secret']=None; out({})
st.setdefault('dbs',{})
if st.get('db') and 'order-db' not in st['dbs']: st['dbs']['order-db']=st['db']
def dbsave():
    st['db']=st['dbs'].get('order-db')
def dbfull(zone_class):  # FAKE_DB_NO_CAPACITY="all" or "db.t4g.micro@ap-south-1c,..."
    v=os.environ.get('FAKE_DB_NO_CAPACITY','').split(',')
    return 'all' in v or zone_class in v
if s=='rds':
    did=opt('--db-instance-identifier')
    if c=='describe-db-instances':
        if did:
            if did not in st['dbs']: fail('DBInstanceNotFound')
            out({"DBInstances":[st['dbs'][did]]})
        out({"DBInstances":list(st['dbs'].values())})
    if c=='describe-db-engine-versions': out(['17.4','17.5','17.7'])
    if c=='create-db-instance':
        req=json.load(open(opt('--cli-input-json')[7:]))
        open('/tmp/fakeaws/dbrequest.json','w').write(json.dumps(req))
        st['dbs'][req['DBInstanceIdentifier']]={"DBInstanceIdentifier":req['DBInstanceIdentifier'],"DBInstanceStatus":"creating","DBInstanceClass":req['DBInstanceClass'],"AvailabilityZone":"ap-south-1c","Endpoint":{"Address":req['DBInstanceIdentifier']+".abc.ap-south-1.rds.amazonaws.com"},"pw":req['MasterUserPassword']}; dbsave(); out({})
    if c=='wait':
        if a[2]=='db-instance-available' and did in st['dbs'] and st['dbs'][did]['DBInstanceStatus']!='stopped': st['dbs'][did]['DBInstanceStatus']='available'
        if a[2]=='db-instance-deleted': st['dbs'].pop(did,None)
        dbsave(); save(); sys.exit(0)
    if c=='delete-db-instance': st['dbs'][did]['DBInstanceStatus']='deleting'; dbsave(); out({})
    if c=='start-db-instance':
        d=st['dbs'][did]
        if d['DBInstanceStatus']!='stopped': fail('InvalidDBInstanceState: not stopped')
        if dbfull(d['DBInstanceClass']+'@'+d['AvailabilityZone']): fail('\naws: [ERROR]: An error occurred (InsufficientDBInstanceCapacity) when calling the StartDBInstance operation: Cannot start the DB instance %s because there is no capacity for your instance class %s in AZ %s.'%(did,d['DBInstanceClass'],d['AvailabilityZone']))
        d['DBInstanceStatus']='starting'; dbsave(); out({})
    if c=='stop-db-instance':
        if st['dbs'][did]['DBInstanceStatus']!='available': fail('InvalidDBInstanceState')
        st['dbs'][did]['DBInstanceStatus']='stopped'; dbsave(); out({})
    if c=='modify-db-instance':
        if opt('--db-instance-class'): st['dbs'][did]['DBInstanceClass']=opt('--db-instance-class')
        dbsave(); out({})
    if c=='restore-db-instance-to-point-in-time':
        q=json.load(open(opt('--cli-input-json')[7:])); open('/tmp/fakeaws/restorerequest.json','w').write(json.dumps(q))
        assert q['UseLatestRestorableTime'] is True and isinstance(q['VpcSecurityGroupIds'],list) and q['SourceDBInstanceIdentifier'] in st['dbs'], q
        open('/tmp/fakeaws/tried','a').write(q['DBInstanceClass']+'@'+q['AvailabilityZone']+'\n')
        if dbfull(q['DBInstanceClass']+'@'+q['AvailabilityZone']): fail('\naws: [ERROR]: An error occurred (InsufficientDBInstanceCapacity) when calling the RestoreDBInstanceToPointInTime operation: no capacity')
        t=q['TargetDBInstanceIdentifier']
        if t in st['dbs']: fail('DBInstanceAlreadyExists')
        st['dbs'][t]={"DBInstanceIdentifier":t,"DBInstanceStatus":"creating","DBInstanceClass":q['DBInstanceClass'],"AvailabilityZone":q['AvailabilityZone'],"Endpoint":{"Address":t+".abc.ap-south-1.rds.amazonaws.com"}}; dbsave(); out({})
if s=='ec2' and c=='describe-availability-zones': out({"AvailabilityZones":[{"ZoneName":z} for z in ['ap-south-1a','ap-south-1b','ap-south-1c']]})
if s=='ec2' and c=='create-vpc-endpoint':
    assert '--dry-run' in a and opt('--service-name')=='com.amazonaws.ap-south-1.elasticache'
    m=os.environ.get('FAKE_VPCE','ok')
    fail('An error occurred (DryRunOperation) when calling the CreateVpcEndpoint operation: Request would have succeeded, but DryRun flag is set.' if m=='ok' else 'An error occurred (UnauthorizedOperation) when calling the CreateVpcEndpoint operation: You are not authorized to perform this operation.')
if s=='elasticache':
    if c=='describe-serverless-caches':
        if not st['cache']: fail('ServerlessCacheNotFoundFault')
        st['cache']['n']=st['cache'].get('n',0)+1
        if st['cache']['Status']=='deleting':
            if st['cache']['n']>2: st['cache']=None; json.dump(st,open(S,'w')); fail('ServerlessCacheNotFoundFault')
        elif st['cache']['Status']=='creating' and st['cache']['n']>2: st['cache']['Status']='create-failed' if os.environ.get('FAKE_CACHE_FAIL') else 'available'
        out({"ServerlessCaches":[st['cache']]})
    if c=='create-serverless-cache':
        st['cache']={"Status":"creating","CreateTime":__import__('datetime').datetime.now(__import__('datetime').timezone.utc).replace(tzinfo=None).isoformat()+"Z","Endpoint":{"Address":"order-cache-xyz.serverless.aps1.cache.amazonaws.com","Port":6379},"subnets":[x for x in a if x.startswith('subnet-')],"limits":opt('--cache-usage-limits')}; out({})
    if c=='delete-serverless-cache':
        if not st['cache'] or st['cache']['Status'] in ('deleting','creating'): fail('InvalidServerlessCacheStateFault')
        st['cache']['Status']='deleting'; st['cache']['n']=0; out({})
    if c=='describe-events':
        assert opt('--source-type') in ('serverless-cache','replication-group') and opt('--source-identifier')=='order-cache' and opt('--duration')=='120'
        import datetime as D
        st['evcalls']=st.get('evcalls',0)+1
        now=D.datetime.now(D.timezone.utc).replace(tzinfo=None)
        ev=[{"SourceIdentifier":"order-cache","SourceType":opt('--source-type'),"Message":"OLD: Failed to create cache order-cache. You do not have permissions to create a VPC endpoint.","Date":(now-D.timedelta(hours=1)).isoformat()+"+00:00"}]
        if st['evcalls']>=int(os.environ.get('FAKE_EVENT_AFTER','2')):
            ev.append({"SourceIdentifier":"order-cache","SourceType":opt('--source-type'),"Message":os.environ.get('FAKE_EVENT_MSG',"Failed to create cache order-cache. You do not have permissions to create a VPC endpoint."),"Date":now.isoformat()+"+00:00"})
        out({"Events":ev})
    if c=='describe-cache-subnet-groups':
        if not st.get('csg'): fail('CacheSubnetGroupNotFoundFault')
        out({"CacheSubnetGroups":[st['csg']]})
    if c=='create-cache-subnet-group':
        ids=[x for x in a if x.startswith('subnet-')]
        if len(ids)<2: bad('cache subnet ids')
        st['csg']={"CacheSubnetGroupName":opt('--cache-subnet-group-name'),"subnets":ids}; out({})
    if c=='delete-cache-subnet-group':
        if st.get('rg'): fail('CacheSubnetGroupInUse')
        st['csg']=None; out({})
    if c=='describe-replication-groups':
        rg=st.get('rg')
        if not rg: fail('ReplicationGroupNotFoundFault')
        rg['n']+=1
        if rg['Status']=='deleting' and rg['n']>2: st['rg']=None; save(); fail('ReplicationGroupNotFoundFault')
        if rg['Status']=='creating' and rg['n']>2: rg['Status']='create-failed' if os.environ.get('FAKE_CACHE_FAIL') else 'available'
        out({"ReplicationGroups":[{"ReplicationGroupId":"order-cache","Status":rg['Status'],"CacheNodeType":rg['type'],"ReplicationGroupCreateTime":rg['CreateTime'],"NodeGroups":[{"PrimaryEndpoint":{"Address":"master.order-cache.abc.aps1.cache.amazonaws.com","Port":6379}}]}]})
    if c=='create-replication-group':
        if st.get('rg') or st.get('cache'): fail('ReplicationGroupAlreadyExists')
        if not st.get('csg') or opt('--cache-subnet-group-name')!=st['csg']['CacheSubnetGroupName']: fail('CacheSubnetGroupNotFoundFault')
        for need in ('--transit-encryption-enabled',):
            if need not in a: bad('missing '+need)
        if opt('--engine')!='valkey' or opt('--num-cache-clusters')!='1' or not (opt('--security-group-ids') or '').startswith('sg-'): bad('rg args')
        t=opt('--cache-node-type')
        if t in os.environ.get('FAKE_NO_ROOM','').split(','): fail('An error occurred (InsufficientCacheClusterCapacityFault) when calling the CreateReplicationGroup operation: cache.t4g.micro (VPC) is not currently supported in the availability zone')
        import datetime as D
        st['rg']={"Status":"creating","n":0,"type":t,"CreateTime":D.datetime.now(D.timezone.utc).replace(tzinfo=None).isoformat()+"Z"}; out({})
    if c=='delete-replication-group':
        rg=st.get('rg')
        if not rg or rg['Status'] in ('deleting','creating'): fail('InvalidReplicationGroupStateFault')
        rg['Status']='deleting'; rg['n']=0; out({})
st.setdefault('iam',{"role":False,"profile":False}); st.setdefault('kafka',None)

st.setdefault('roles',{}); st.setdefault('app',None); st.setdefault('ns',None); st.setdefault('disc',None)
st.setdefault('api',None); st.setdefault('link',None); st.setdefault('logs',False)
FAPP=os.environ.get('FAKE_APP_FAIL')
def rn(): return opt('--role-name')
if s=='iam' and c in ('get-open-id-connect-provider','create-open-id-connect-provider','delete-open-id-connect-provider'):
    if c=='get-open-id-connect-provider':
        assert opt('--open-id-connect-provider-arn')=='arn:aws:iam::123456789012:oidc-provider/token.actions.githubusercontent.com'
        (out({"Url":"token.actions.githubusercontent.com"}) if st.get('oidc') else fail('NoSuchEntity'))
    if c=='create-open-id-connect-provider':
        assert opt('--url')=='https://token.actions.githubusercontent.com' and opt('--client-id-list')=='sts.amazonaws.com', a
        st['oidc']=True; out({"OpenIDConnectProviderArn":"arn:aws:iam::123456789012:oidc-provider/token.actions.githubusercontent.com"})
    if c=='delete-open-id-connect-provider': st['oidc']=False; out({})
if s=='iam' and rn()=='order-github-deploy':
    r=st.setdefault('roles',{})
    if c=='get-role': (out({"Role":{"Arn":"arn:aws:iam::123456789012:role/order-github-deploy"}}) if 'order-github-deploy' in r else fail('NoSuchEntity'))
    if c in ('create-role','update-assume-role-policy'):
        doc=json.load(open((opt('--assume-role-policy-document') or opt('--policy-document'))[7:]))
        stmt=doc['Statement']; assert isinstance(stmt,list), doc
        cond=stmt[0]['Condition']
        assert stmt[0]['Principal']['Federated'].endswith('oidc-provider/token.actions.githubusercontent.com'), doc
        assert cond['StringEquals']=={'token.actions.githubusercontent.com:aud':'sts.amazonaws.com'}, doc
        subs=cond['StringLike']['token.actions.githubusercontent.com:sub']; assert isinstance(subs,list) and len(subs)==2, doc
        r.setdefault('order-github-deploy',{"att":[],"inline":{}})['trust']=doc; out({})
    if c=='put-role-policy':
        doc=json.load(open(opt('--policy-document')[7:]))
        for x in doc['Statement']: assert isinstance(x['Action'],list) and isinstance(x['Resource'],str), x
        r['order-github-deploy']['inline'][opt('--policy-name')]=doc; out({})
    if c=='list-role-policies': out({"PolicyNames":list(r['order-github-deploy']['inline'])})
    if c=='delete-role-policy': r['order-github-deploy']['inline'].pop(opt('--policy-name'),None); out({})
    if c=='delete-role': r.pop('order-github-deploy',None); out({})
if s=='iam' and (rn() not in (None,'order-kafka-role') or c=='create-service-linked-role'):
    r=st['roles']
    if c=='get-role': (out({"Role":{"Arn":"arn:aws:iam::123456789012:role/"+rn()}}) if rn() in r else fail('NoSuchEntity'))
    if c=='create-service-linked-role': r['AWSServiceRoleForECS']={}; out({})
    if c=='create-role':
        doc=json.load(open(opt('--assume-role-policy-document')[7:])); assert doc['Statement'][0]['Principal']['Service']=='ecs-tasks.amazonaws.com', doc
        r[rn()]={"att":[],"inline":{}}; out({"Role":{"Arn":"x"}})
    if c=='attach-role-policy': r[rn()]['att'].append(opt('--policy-arn')); out({})
    if c=='put-role-policy':
        doc=json.load(open(opt('--policy-document')[7:])); st2=doc['Statement'];
        assert isinstance(st2,list) and st2[0]['Resource'].startswith('arn:aws:secretsmanager'), doc
        r[rn()]['inline'][opt('--policy-name')]=doc; out({})
    if c=='delete-role-policy': r[rn()]['inline'].pop(opt('--policy-name'),None); out({})
    if c=='detach-role-policy': r[rn()]['att']=[x for x in r[rn()]['att'] if x!=opt('--policy-arn')]; out({})
    if c=='delete-role':
        if r[rn()]['att'] or r[rn()]['inline']: fail('DeleteConflict: policies still attached')
        del r[rn()]; out({})
if s=='secretsmanager' and c=='describe-secret' and st['secret']: out({"Name":"order-service/app","ARN":"arn:aws:secretsmanager:ap-south-1:123456789012:secret:order-service/app-AbCdEf"})
if s=='ecr':
    if c=='get-login-password': print('FAKE-ECR-PASSWORD'); sys.exit(0)
    if c=='describe-images' and opt('--image-ids'):
        tag=opt('--image-ids').split('=',1)[1]
        if tag in st.get('images',[]): out({"imageDetails":[{"imageTags":[tag]}]})
        fail('ImageNotFoundException')
    if c=='describe-images':
        if os.environ.get('FAKE_NO_IMAGE') or st.get('ecr_gone'): fail('RepositoryNotFoundException')
        out({"imageDetails":[{"imageTags":["v1"],"imagePushedAt":"2026-12-24T10:00:00+05:30","imageSizeInBytes":200000000},{"imageTags":["v2"],"imagePushedAt":"2026-12-24T12:00:00+05:30","imageSizeInBytes":200000000}]})
    if c=='describe-repositories': (fail('RepositoryNotFoundException') if st.get('ecr_gone') else out({}))
    if c=='delete-repository': st['ecr_gone']=True; out({})
if s=='logs':
    if c=='describe-log-groups': out({"logGroups":[{"logGroupName":"/ecs/order-app"}] if st['logs'] else []})
    if c=='create-log-group': st['logs']=True; out({})
    if c=='put-retention-policy': assert opt('--retention-in-days')=='7'; out({})
    if c=='delete-log-group': st['logs']=False; out({})
    if c=='describe-log-streams': out({"logStreams":[{"logStreamName":"app/app/abc"}]})
    if c=='filter-log-events':
        import datetime
        since=int(opt('--start-time')); ev=[]
        lf=os.environ.get('FAKE_APP_LOG')
        if lf and os.path.exists(lf):
            for line in open(lf, errors='replace'):
                try: t=datetime.datetime.fromisoformat(line[:24].replace('Z','+00:00')).timestamp()*1000
                except Exception: continue
                if t>=since: ev.append({"message":line})
        out({"events":ev})
    if c=='get-log-events': out({"events":[{"message":"APPLICATION FAILED TO START: Not safe to start on AWS: JWT_SECRET is not set"}]})
if s=='servicediscovery':
    if c=='list-namespaces': out({"Namespaces":[st['ns']] if st['ns'] else []})
    if c=='create-private-dns-namespace': assert opt('--vpc')=='vpc-1'; st['ns']={"Id":"ns-1","Name":opt('--name')}; out({"OperationId":"op-1"})
    if c=='get-operation': out({"Operation":{"Status":"SUCCESS"}})
    if c=='list-services': out({"Services":[st['disc']] if st['disc'] else []})
    if c=='create-service':
        q=json.load(open(opt('--cli-input-json')[7:])); assert q['DnsConfig']['DnsRecords']==[{"Type":"SRV","TTL":10}], q
        st['disc']={"Id":"srv-1","Name":q['Name'],"Arn":"arn:aws:servicediscovery:ap-south-1:123456789012:service/srv-1"}; out({"Service":st['disc']})
    if c=='delete-service':
        if st['app']: fail('ResourceInUse')
        st['disc']=None; out({})
    if c=='delete-namespace':
        if st['disc']: fail('ResourceInUse')
        st['ns']=None; out({})
if s=='ecs':
    if c=='create-cluster': st['cluster']=True; out({"cluster":{"status":"ACTIVE"}})
    if c=='describe-clusters': out({"clusters":[{"status":"ACTIVE"}] if st.get('cluster') else []})
    if c=='delete-cluster':
        if st['app']: fail('ClusterContainsServicesException')
        st['cluster']=False; out({})
    if c=='register-task-definition':
        q=json.load(open(opt('--cli-input-json')[7:])); open('/tmp/fakeaws/taskdef.json','w').write(json.dumps(q,indent=1))
        for ro in ('taskDefinitionArn','revision','status','requiresAttributes','compatibilities','registeredAt','registeredBy'):
            if ro in q: bad('read-only field '+ro)
        cd=q['containerDefinitions']; assert isinstance(cd,list) and isinstance(cd[0]['secrets'],list) and isinstance(cd[0]['portMappings'],list), q
        assert all(x['valueFrom'].startswith('arn:aws:secretsmanager') for x in cd[0]['secrets'])
        assert q['requiresCompatibilities']==['FARGATE'] and q['executionRoleArn'].startswith('arn:aws:iam')
        st['rev']=st.get('rev',0)+1; st['taskdef']=dict(q,taskDefinitionArn="arn:td:order-app:%d"%st['rev'],revision=st['rev'],status="ACTIVE",compatibilities=["EC2","FARGATE"],registeredAt="2026-12-25",requiresAttributes=[{"name":"x"}]); out({"taskDefinition":{"taskDefinitionArn":"arn:td:order-app:%d"%st['rev'],"revision":st['rev']}})
    if c=='describe-task-definition': out({"taskDefinition":st['taskdef']})
    if c=='create-service':
        if not st.get('cluster'): fail('ClusterNotFoundException')
        q=json.load(open(opt('--cli-input-json')[7:])); open('/tmp/fakeaws/servicerequest.json','w').write(json.dumps(q,indent=1))
        n=q['networkConfiguration']['awsvpcConfiguration']; assert isinstance(n['subnets'],list) and len(n['subnets'])==3 and isinstance(n['securityGroups'],list), n
        assert q['serviceRegistries'][0]['registryArn'].startswith('arn:aws:servicediscovery'), q
        st['app']={"status":"ACTIVE","desiredCount":1,"runningCount":0,"n":0,"taskDefinition":q['taskDefinition']}; out({})
    if c=='update-service':
        if opt('--desired-count') is not None: st['app']['desiredCount']=int(opt('--desired-count'))
        st['app']['n']=0
        if opt('--task-definition'): st['app']['taskDefinition']=opt('--task-definition')
        out({})
    if c=='describe-services':
        if not st.get('cluster'): fail('ClusterNotFoundException')
        ap=st['app']
        if not ap: out({"services":[],"failures":[{"reason":"MISSING"}]})
        ap['n']+=1; done=ap['n']>2
        if FAPP: state='FAILED' if done else 'IN_PROGRESS'
        else: state='COMPLETED' if done else 'IN_PROGRESS'
        if done and not FAPP: ap['runningCount']=ap['desiredCount']
        o=dict(ap); o['deployments']=[{"status":"PRIMARY","rolloutState":state,"taskDefinition":ap['taskDefinition']}]
        o['events']=[{"message":"(service order-app) deployment failed: tasks failed to start."}] if FAPP else [{"message":"(service order-app) has reached a steady state."}]
        out({"services":[o]})
    if c=='list-tasks': out({"taskArns":["arn:task:1"] if FAPP else []})
    if c=='describe-tasks': out({"tasks":[{"stoppedReason":"Essential container in task exited","containers":[{"exitCode":1,"reason":None}]}]})
    if c=='delete-service': st['app']=None; out({})
    if c=='wait': save(); sys.exit(0)
if s=='apigatewayv2':
    if c=='get-vpc-links': out({"Items":[st['link']] if st['link'] else []})
    if c=='create-vpc-link':
        i=a.index('--subnet-ids'); assert a[i+1:i+4]==['subnet-a','subnet-b','subnet-c'], a
        st['link']={"Name":opt('--name'),"VpcLinkId":"vl-1","VpcLinkStatus":"PENDING","n":0}; out(st['link'])
    if c=='get-vpc-link':
        st['link']['n']+=1
        if st['link']['n']>1: st['link']['VpcLinkStatus']='AVAILABLE'
        out(st['link'])
    if c=='delete-vpc-link': st['link']=None; out({})
    if c=='get-apis': out({"Items":[st['api']] if st['api'] else []})
    if c=='create-api':
        assert opt('--protocol-type')=='HTTP'; st['api']={"Name":opt('--name'),"ApiId":"api1","ApiEndpoint":"https://api1.execute-api.ap-south-1.amazonaws.com","integ":[],"routes":[],"stages":[]}; out(st['api'])
    if c=='get-integrations': out({"Items":st['api']['integ']})
    if c=='create-integration':
        q=json.load(open(opt('--cli-input-json')[7:])); assert q['ConnectionType']=='VPC_LINK' and q['IntegrationUri'].startswith('arn:aws:servicediscovery') and q['ConnectionId']=='vl-1', q
        it={"IntegrationId":"int1"}; st['api']['integ'].append(it); out(it)
    if c=='get-routes': out({"Items":st['api']['routes']})
    if c=='create-route':
        assert opt('--route-key')=='$default' and opt('--target')=='integrations/int1', a
        st['api']['routes'].append({"RouteKey":"$default"}); out({})
    if c=='get-stages': out({"Items":st['api']['stages']})
    if c=='create-stage':
        assert opt('--stage-name')=='$default' and opt('--default-route-settings')=='ThrottlingBurstLimit=50,ThrottlingRateLimit=20', a
        st['api']['stages'].append({"StageName":"$default"}); out({})
    if c=='delete-api': st['api']=None; out({})
if s=='ec2' and c=='delete-security-group' and opt('--group-id')=='sg-order-link-sg' and st['link']: fail('DependencyViolation')

if s=='iam':
    if c=='get-role': (out({}) if st['iam']['role'] else fail('NoSuchEntity'))
    if c=='get-instance-profile': (out({"InstanceProfile":{"Roles":[{"RoleName":"order-kafka-role"}] if st['iam'].get('inprofile') else []}}) if st['iam']['profile'] else fail('NoSuchEntity'))
    if c=='create-role':
        p=opt('--assume-role-policy-document'); json.load(open(p[7:])); st['iam']['role']=True; out({})
    if c=='create-instance-profile': st['iam']['profile']=True; out({})
    if c=='attach-role-policy': st['iam']['policy']=True; out({})
    if c=='add-role-to-instance-profile':
        if st['iam'].get('inprofile'): fail('LimitExceeded: Cannot exceed quota for InstanceSessionsPerInstanceProfile: 1')
        st['iam']['inprofile']=True; out({})
    if c=='remove-role-from-instance-profile': st['iam']['inprofile']=False; out({})
    if c=='detach-role-policy': st['iam']['policy']=False; out({})
    if c=='delete-instance-profile': st['iam']['profile']=False; out({})
    if c=='delete-role': st['iam']['role']=False; out({})
if s=='ec2':
    if c=='describe-instances':
        k=st['kafka']; out({"Reservations":[{"Instances":[k]}] if k else []})
    if c=='run-instances':
        req=json.load(open(opt('--cli-input-json')[7:])); open('/tmp/fakeaws/runrequest.json','w').write(json.dumps(req))
        import base64; assert 'docker run' in base64.b64decode(req['UserData']).decode()
        assert req['NetworkInterfaces'][0]['Groups']==['sg-order-data-sg'], req['NetworkInterfaces']
        sub=req['NetworkInterfaces'][0]['SubnetId']; typ=req['InstanceType']; open('/tmp/fakeaws/tried','a').write(typ+'@'+sub+'\n')
        assert req['CreditSpecification']=={'CpuCredits':'standard'}
        assert ('arm64' in req['ImageId'])==(typ=='t4g.small'), req['ImageId']
        if typ+'@'+sub in os.environ.get('FAKE_UNSUPPORTED','').split(','):
            fail('\naws: [ERROR]: An error occurred (Unsupported) when calling the RunInstances operation: Your requested instance type ('+typ+') is not supported in your requested Availability Zone.')
        nc=os.environ.get('FAKE_NO_CAPACITY','').split(',')
        if typ in nc or typ+'@'+sub in nc:
            fail('\naws: [ERROR]: An error occurred (InsufficientInstanceCapacity) when calling the RunInstances operation (reached max retries: 2): We currently do not have sufficient t4g.small capacity in the Availability Zone you requested.')
        if os.environ.get('FAKE_OTHER_ERROR'): fail('\naws: [ERROR]: An error occurred (UnauthorizedOperation) when calling the RunInstances operation: You are not authorized.')
        st['kafka']={"InstanceId":"i-0kafka","InstanceType":typ,"State":{"Name":"pending"},"PrivateIpAddress":"172.31.5.10","Placement":{"AvailabilityZone":{"subnet-a":"ap-south-1a","subnet-b":"ap-south-1b","subnet-c":"ap-south-1c"}[sub]}}; out({"Instances":[st['kafka']]})
    if c=='wait':
        if st['kafka']:
            st['kafka']['State']['Name']={'instance-running':'running','instance-stopped':'stopped'}.get(a[2],st['kafka']['State']['Name'])
            if a[2]=='instance-terminated': st['kafka']=None
        save(); sys.exit(0)
    if c=='stop-instances': st['kafka']['State']['Name']='stopping'; out({})
    if c=='start-instances':
        if os.environ.get('FAKE_START_NO_CAPACITY'): fail('\naws: [ERROR]: An error occurred (InsufficientInstanceCapacity) when calling the StartInstances operation: Insufficient capacity.')
        st['kafka']['State']['Name']='pending'; out({})
    if c=='describe-instance-types': out({"InstanceTypes":[{"InstanceType":t} for t in ['t4g.small','t3.small']]})
    if c=='terminate-instances': out({})
if s=='ssm':
    if c=='describe-instance-information': out({"InstanceInformationList":[{"PingStatus":"Online"}]})
    if c=='send-command':
        req=json.load(open(opt('--cli-input-json')[7:])); open('/tmp/fakeaws/ssmrequest.json','w').write(json.dumps(req)); out({"Command":{"CommandId":"cmd-1"}})
    if c=='get-command-invocation':
        res=os.environ.get('FAKE_CHECK','PASS')
        out({"Status":"Success","StandardOutputContent":"== 1. Kafka container:\nkafka: Up 3 minutes\n...\nCHECK RESULT: "+res,"StandardErrorContent":""})
fail('fake aws: unknown '+' '.join(a))
