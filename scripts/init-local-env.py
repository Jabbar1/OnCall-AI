#!/usr/bin/env python3
"""Generate disposable local credentials without printing them or replacing an existing file."""
import os
import secrets
from pathlib import Path
path = Path(__file__).resolve().parent.parent / '.env'
try:
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
except FileExistsError:
    print('.env already exists; left unchanged')
else:
    with os.fdopen(fd, 'w') as output:
        output.write('QCS_DB_PASSWORD=' + secrets.token_hex(24) + '\n')
        output.write('QCS_MYSQL_ROOT_PASSWORD=' + secrets.token_hex(24) + '\n')
    print('Created ignored .env with local-only generated credentials')
