"""Run Playwright with a fresh care_suite schema, a dedicated backend and Vite preview."""

import os
import socket
import subprocess
import time
from pathlib import Path
from urllib.request import urlopen

import care_suite as suite
import check_admin_stages as stages
import check_repairs as client


def free_port():
    with socket.socket() as probe:
        probe.bind(('127.0.0.1', 0))
        return probe.getsockname()[1]


def run():
    frontend = suite.BACKEND.parent / 'frontend'
    output = Path(os.environ.get('ZX_TEST_WEB', frontend / 'dist')).resolve()
    if not (output / 'index.html').is_file() or not suite.JAR.is_file():
        raise RuntimeError('Build frontend and backend before running this check')
    suite.PORT = free_port()
    client.BASE = f'http://127.0.0.1:{suite.PORT}/api'
    web = free_port()
    while web == suite.PORT:
        web = free_port()
    origin = f'http://127.0.0.1:{web}'
    os.environ['APP_CORS_ALLOWED_ORIGINS'] = origin
    print(suite.DATABASE, suite.FOLDER, flush=True)
    suite.fixtures()
    backend = suite.start('admin-browser')
    try:
        stages.alerts()
        stages.statistics()
        stages.customization()
        stages.report_checks()
        suite.sql(
            """
            UPDATE space SET occupancy_status='occupied',safety_rating='A',risks='[]',facilities='[]';
            UPDATE push_log SET status='SUCCESS' WHERE delivery_key IS NULL;
        """
        )
        # Never pass the database connection environment into frontend tools.
        env = {
            key: value for key, value in os.environ.items() if not key.startswith(('DB_', 'MYSQL_', 'JWT_'))
        }
        env.update(
            BACKEND_ORIGIN=client.BASE[:-4],
            FRONTEND_URL=origin,
            ZX_ADMIN_FIXTURES='1',
            CARE_E2E_PASSWORD='123456',
        )
        with (suite.FOLDER / 'vite.log').open('wb') as log:
            vite = subprocess.Popen(
                [
                    'node',
                    'node_modules/vite/bin/vite.js',
                    'preview',
                    '--outDir',
                    str(output),
                    '--host',
                    '127.0.0.1',
                    '--port',
                    str(web),
                    '--strictPort',
                ],
                cwd=frontend,
                env=env,
                stdout=log,
                stderr=subprocess.STDOUT,
            )
            try:
                for _ in range(60):
                    if vite.poll() is not None:
                        raise RuntimeError('Vite failed, see ' + str(suite.FOLDER / 'vite.log'))
                    try:
                        with urlopen(origin + '/login', timeout=2) as response:
                            if response.status == 200:
                                break
                    except OSError:
                        time.sleep(0.3)
                else:
                    raise RuntimeError('Vite preview did not start')
                subprocess.run(
                    [
                        'node',
                        'node_modules/@playwright/test/cli.js',
                        'test',
                        *(['admin-seven.spec.ts'] if os.getenv('ZX_TEST_ONLY_7') else
                          ['admin-stages.spec.ts','tab-session.spec.ts','admin-seven.spec.ts']),
                        '--workers',
                        '1',
                        '--reporter',
                        'list',
                        '--output',
                        str(suite.FOLDER / 'tests-ui'),
                    ],
                    cwd=frontend,
                    env=env,
                    check=True,
                )
            finally:
                vite.terminate()
                vite.wait(timeout=20)
    finally:
        backend.terminate()
        backend.wait(timeout=25)


if __name__ == '__main__':
    run()
