#!/usr/bin/env python3
"""Read a signer fingerprint from verified apksigner --print-certs-pem output."""

import base64
import hashlib
from pathlib import Path
import re
import sys


def signer_fingerprint(output: str) -> str:
    blocks = re.findall(
        r"-----BEGIN CERTIFICATE-----(.*?)-----END CERTIFICATE-----", output, re.DOTALL
    )
    fingerprints = {
        hashlib.sha256(base64.b64decode("".join(block.split()), validate=True)).hexdigest()
        for block in blocks
    }
    if len(fingerprints) != 1:
        raise ValueError("Expected a single signing certificate, possibly repeated.")
    return fingerprints.pop()


if __name__ == "__main__":
    try:
        print(signer_fingerprint(Path(sys.argv[1]).read_text(encoding="utf-8")))
    except (ValueError, OSError) as error:
        sys.exit(str(error))
