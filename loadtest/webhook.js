import crypto from "k6/crypto";
import http from "k6/http";
import { check } from "k6";

export const options = {
  stages: [
    { duration: "20s", target: 5 },
    { duration: "20s", target: 20 },
    { duration: "20s", target: 0 },
  ],
};

const secret = __ENV.WEBHOOK_SECRET || "dev-webhook-secret";

export default function () {
  const body = JSON.stringify({ zen: "load-test", hook_id: 1 });
  const signature = "sha256=" + crypto.hmac("sha256", secret, body, "hex");
  const response = http.post("http://localhost:8080/webhooks/github", body, {
    headers: {
      "Content-Type": "application/json",
      "X-GitHub-Event": "ping",
      "X-GitHub-Delivery": `k6-${__VU}-${__ITER}`,
      "X-Hub-Signature-256": signature,
    },
  });
  check(response, { "accepted": (r) => r.status === 202 });
}
