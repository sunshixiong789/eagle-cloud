"""先执行 verifyServiceTemplate，并分别在生成的根目录和 build/minimal 执行 bootJar。"""
import json
import time
import uuid
from contextlib import ExitStack

from recovery import ROOT, PG, REDIS, docker, check

INSPECT = """
import json, urllib.request as u
data=json.load(u.urlopen('http://consul:8500/v1/health/service/sample', timeout=3))
endpoints=[]
for row in data:
    service=row['Service']
    ip=service['Address']
    port=service['Port']
    assert port == 8089 and service['ID'] == f'sample-{ip}-{port}'.replace('.', '-'), service['ID']
    assert all(item['Status']=='passing' for item in row['Checks'])
    assert json.load(u.urlopen(f'http://{ip}:18089/actuator/health/readiness',timeout=2))['status']=='UP'
    import socket
    socket.create_connection((ip,port), timeout=2).close()
    endpoints.append(ip)
print(json.dumps(sorted(endpoints)))
"""


def verify(folder):
    jar, = (folder / 'build/libs').glob('*.jar')
    network = "eagle-discovery-" + uuid.uuid4().hex[:12]
    with ExitStack() as stack:
        docker('network', 'create', '--internal', network)
        stack.callback(docker, 'network', 'rm', network)

        def start(alias, image, *args, env=(), artifact=None):
            options = [value for item in env for value in ('-e', item)]
            cid = docker('create', '--network', network, '--network-alias', alias,
                         *options, image, *args).decode().strip()
            stack.callback(docker, 'rm', '-f', '-v', cid)
            if artifact:
                docker('cp', str(artifact), cid + ':/tmp/app.jar')
            docker('start', cid)
            return cid

        consul = start('consul', 'hashicorp/consul:1.20', 'agent', '-dev', '-client=0.0.0.0')
        start('cache', REDIS)
        start('db', PG, env=['POSTGRES_HOST_AUTH_METHOD=trust', 'POSTGRES_DB=eagle_sample'])
        password = uuid.uuid4().hex
        start('mq', 'rabbitmq:4.2-management', env=['RABBITMQ_DEFAULT_USER=sample', 'RABBITMQ_DEFAULT_PASS='+password])
        probe = start('check', 'python:3.12.12-slim-bookworm', 'sleep', '1800')
        observed = []

        def app(alias):
            return start(alias, 'eclipse-temurin:25-jre-alpine', 'sh', '-ec',
                         'export CONSUL_INSTANCE_IP=$(hostname -i | cut -d" " -f1); '
                         'exec java -Xmx384m -XX:ActiveProcessorCount=2 -jar /tmp/app.jar',
                         env=['SPRING_PROFILES_ACTIVE=prod', 'CONSUL_HOST=consul', 'CONSUL_CONFIG_ENABLED=false',
                              'DB_HOST=db', 'REDIS_HOST=cache', 'RABBITMQ_HOST=mq', 'RABBITMQ_USERNAME=sample',
                              'RABBITMQ_PASSWORD='+password], artifact=jar)

        def address(cid):
            return docker('inspect', '-f', '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}', cid).decode().strip()

        def expect(*ids):
            expected = sorted(address(cid) for cid in ids)
            for _ in range(90):
                if any(docker('inspect', '-f', '{{.State.Running}}', cid).strip() != b'true' for cid in ids):
                    break
                try:
                    actual = json.loads(docker('exec', probe, 'python', '-c', INSPECT))
                    if actual == expected:
                        observed.append(len(actual))
                        return
                except RuntimeError:
                    pass
                time.sleep(2)
            for cid in ids:
                log = docker('logs', '--tail', '35', cid).decode().replace(password, '[hidden]')
                print(log[-4000:])
            print(docker('exec', consul, 'consul', 'catalog', 'services').decode())
            raise RuntimeError('注册或健康检查不符合实际副本数')

        first = app('first')
        expect(first)
        original = address(first)
        docker('kill', first)
        docker('start', first)
        expect(first)
        check(original == address(first), '异常重启后地址变化')
        second = app('second')
        expect(first, second)
        docker('stop', '-t', '35', second)
        expect(first)
        print(json.dumps(dict(sample=folder.name, registrations=observed, same_address=True)), flush=True)


if __name__ == '__main__':
    base = ROOT / 'build/verify-service-template/eagle-sample-service'
    for project in (base / 'build/minimal', base):
        verify(project)
