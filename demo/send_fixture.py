"""Submit the bundled sample PR to the local fixture gateway."""

import hashlib
import hmac
import json
import os
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen
from uuid import uuid4


def main():
    here = Path(__file__).resolve().parent
    catalog = json.loads((here / "fixtures" / "catalog.json").read_text())
    repo = "acme/review-bot-demo"
    number = 12
    fixture = catalog["repos"][repo][str(number)]
    body = json.dumps({
        "action": "opened",
        "number": number,
        "pull_request": {
            "number": number,
            "title": fixture["title"],
            "head": {"sha": fixture["headSha"]},
            "base": {"sha": "0" * 40},
        },
        "repository": {"full_name": repo},
        "installation": {"id": 42},
    }).encode()
    secret = os.environ.get("GITHUB_WEBHOOK_SECRET", "dev-webhook-secret").encode()
    signature = hmac.new(secret, body, hashlib.sha256).hexdigest()
    request = Request("http://127.0.0.1:8080/webhooks/github", data=body, headers={
        "Content-Type": "application/json",
        "X-GitHub-Event": "pull_request",
        "X-GitHub-Delivery": str(uuid4()),
        "X-Hub-Signature-256": f"sha256={signature}",
    })
    try:
        with urlopen(request, timeout=10) as response:
            if response.headers.get("X-Deduped") == "true":
                print("The sample PR was already submitted.")
            else:
                print(f"Sample PR accepted (HTTP {response.status}). Open http://127.0.0.1:5173")
    except HTTPError as error:
        raise SystemExit(f"Gateway rejected the sample PR (HTTP {error.code}).") from None
    except URLError:
        raise SystemExit("Could not reach the local gateway. Check docker compose ps and wait for it to become healthy.") from None


if __name__ == "__main__":
    main()
