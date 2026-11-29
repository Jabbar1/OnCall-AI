#!/usr/bin/env python3
"""Start the built JAR against a configured local MySQL, check HTTP health, then stop only that process."""
import json
import os
from pathlib import Path
import socket
import subprocess
import time
import urllib.request

root = Path(__file__).resolve().parent.parent
env = os.environ.copy()
java = str(Path(env['JAVA_HOME']) / 'bin/java') if 'JAVA_HOME' in env else 'java'
with socket.socket() as sock:
    sock.bind(('127.0.0.1', 0))
    port = sock.getsockname()[1]
log_path = root / 'build/local-smoke.log'
with log_path.open('w') as log:
    process = subprocess.Popen([java, '-jar', str(root / 'build/libs/qcs-oncall-ai-0.1.0-SNAPSHOT.jar'),
                                '--server.port=' + str(port)], cwd=root, env=env, stdout=log, stderr=log)
    try:
        deadline = time.monotonic() + 60
        while time.monotonic() < deadline:
            if process.poll() is not None:
                raise RuntimeError('App exited; inspect ' + str(log_path))
            try:
                with urllib.request.urlopen('http://127.0.0.1:' + str(port) + '/actuator/health', timeout=2) as response:
                    if json.load(response) == {'status': 'UP'}:
                        print('Built JAR + configured MySQL: HTTP health UP')
                        break
            except (OSError, ValueError):
                pass
            time.sleep(0.25)
        else:
            raise RuntimeError('Startup timed out; inspect ' + str(log_path))
    finally:
        process.terminate()
        try:
            process.wait(timeout=15)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait(timeout=5)
