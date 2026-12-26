// Stand-in for a payment company like Razorpay (D-039). No real money, no card fields. Stays even if Razorpay is added (D-043).
// It can misbehave on purpose: send a webhook twice, late, or never, or its whole API can be slow or failing.
//   API (needs the api key):  POST /orders · GET /orders/:id · POST /orders/:id/refund
//   Demo:                     PUT /mode/normal|slow|failing  (needs the api key; normal again after a restart)
//   Browser:                  GET /pay/:id · POST /pay/:id  (outcome=pay|decline|twice|late|lost)
import { createHmac, randomUUID, timingSafeEqual } from "node:crypto";
import { existsSync, readFileSync, writeFileSync } from "node:fs";
import { createServer } from "node:http";

const { PORT = "9100", PUBLIC_URL = "http://localhost:9100", DATA = "orders.json" } = process.env;
const secret = (file, dev) => (file ? readFileSync(file, "utf8").trim() : dev);   // files when deployed (compose.deploy.yaml)
const API_KEY = secret(process.env.API_KEY_FILE, "dev-api-key"), WEBHOOK_SECRET = secret(process.env.WEBHOOK_SECRET_FILE, "dev-webhook-secret");
const LATE_MS = Number(process.env.LATE_MS ?? 20_000);
const SLOW_MS = 10_000;   // longer than any caller waits
let mode = "normal";

/** Kept in a file: after a restart, open refunds must still find their order. */
const orders = new Map(existsSync(DATA) ? JSON.parse(readFileSync(DATA, "utf8")) : []);
const save = () => writeFileSync(DATA, JSON.stringify([...orders]));
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const statusOf = (o) => (o.status === "open" && Date.now() > Date.parse(o.expiresAt) ? "expired" : o.status);
const view = (o) => ({ id: o.id, checkoutUrl: `${PUBLIC_URL}/pay/${o.id}`, status: statusOf(o), paymentId: o.paymentId, amount: o.amount, refunded: !!o.refunded });

/** Like real gateways: anything but a 2xx answer means "send it again later". */
async function webhook(order, type) {
  const body = JSON.stringify({ type, reference: order.reference, paymentId: order.paymentId, amount: order.amount });
  const signature = createHmac("sha256", WEBHOOK_SECRET).update(body).digest("hex");
  for (let wait = 1000; wait <= 64_000; wait *= 2) {
    try {
      const r = await fetch(order.webhookUrl, { method: "POST", headers: { "Content-Type": "application/json", "X-Signature": signature }, body, signal: AbortSignal.timeout(5000) });
      console.log(`webhook ${type} ${order.id} → ${r.status}`);
      if (r.ok) return;
    } catch (e) {
      console.log(`webhook ${type} ${order.id} failed: ${e.message}`);
    }
    await sleep(wait);
  }
}

async function finish(order, outcome) {
  if (statusOf(order) !== "open") return;
  if (outcome === "decline") {
    order.status = "failed";
    save();
    return webhook(order, "payment.failed");
  }
  order.status = "paid";
  order.paymentId = `pay_${randomUUID()}`;
  save();
  if (outcome === "lost") return console.log(`webhook payment.captured ${order.id} dropped on purpose`);
  if (outcome === "late") await sleep(LATE_MS);
  if (outcome === "twice") webhook(order, "payment.captured");
  return webhook(order, "payment.captured");
}

const page = (o) => `<!doctype html><html lang="en"><meta name="viewport" content="width=device-width"><title>Test payment</title>
<style>body{font:16px system-ui;max-width:26rem;margin:4rem auto;padding:0 1rem}button{display:block;width:100%;margin:.5rem 0;padding:.7rem;font:inherit;cursor:pointer}</style>
<h1>Test payment gateway</h1><p>No real money. Amount: <b>₹${(o.amount / 100).toFixed(2)}</b></p>
${statusOf(o) !== "open" ? `<p>This order is ${statusOf(o)}.</p>` : `<form method="post">
<button name="outcome" value="pay">Pay</button><button name="outcome" value="decline">Decline the card</button>
<h2>Misbehave</h2>
<button name="outcome" value="twice">Pay, webhook sent twice</button>
<button name="outcome" value="late">Pay, webhook ${LATE_MS / 1000} s late</button>
<button name="outcome" value="lost">Pay, webhook never sent</button></form>`}
<p><a href="${o.returnUrl.replace(/[&"<>]/g, (c) => `&#${c.charCodeAt(0)};`)}">Back to the booking</a></p></html>`;

const readBody = async (req) => { let s = ""; for await (const c of req) s += c; return s; };
const authorized = (req) => {
  const given = Buffer.from(req.headers.authorization ?? ""), expected = Buffer.from(`Bearer ${API_KEY}`);
  return given.length === expected.length && timingSafeEqual(given, expected);
};

createServer(async (req, res) => {
  const json = (status, body) => res.writeHead(status, { "Content-Type": "application/json" }).end(JSON.stringify(body));
  try {
    const [, area, id, action] = new URL(req.url, PUBLIC_URL).pathname.split("/");
    if (area === "health") return json(200, { status: "UP" });

    if (area === "mode") {
      if (!authorized(req)) return json(401, { error: "wrong api key" });
      if (req.method !== "PUT" || !["normal", "slow", "failing"].includes(id)) return json(400, { error: "PUT /mode/normal|slow|failing" });
      mode = id;
      console.log(`mode: ${mode}`);
      return json(200, { mode });
    }

    if (area === "orders") {
      if (!authorized(req)) return json(401, { error: "wrong api key" });
      if (mode === "failing") return json(500, { error: "failing on purpose" });
      if (mode === "slow") await sleep(SLOW_MS);
      if (req.method === "POST" && !id) {
        const input = JSON.parse(await readBody(req));
        let order = [...orders.values()].find((o) => o.reference === input.reference);   // same reference → same order
        if (!order) {
          order = { ...input, id: `order_${randomUUID()}`, status: "open" };
          orders.set(order.id, order);
          save();
        }
        return json(200, view(order));
      }
      const order = orders.get(id);
      if (!order) return json(404, { error: "unknown order" });
      if (req.method === "GET") return json(200, view(order));
      if (action === "refund") {
        if (order.status !== "paid") return json(409, { error: "not paid" });
        if (!order.refundId) {
          order.refundId = `rfnd_${randomUUID()}`;
          save();
          setTimeout(() => { order.refunded = true; save(); webhook(order, "refund.processed"); }, 1000);
        }
        return json(200, { refundId: order.refundId });
      }
    }

    if (area === "pay" && orders.has(id)) {
      const order = orders.get(id);
      if (req.method === "GET") return res.writeHead(200, { "Content-Type": "text/html; charset=utf-8" }).end(page(order));
      finish(order, new URLSearchParams(await readBody(req)).get("outcome"));   // not awaited: the browser may leave first
      return res.writeHead(303, { Location: order.returnUrl }).end();
    }
    json(404, { error: "not found" });
  } catch (e) {
    console.error(e);
    if (!res.headersSent) json(400, { error: "bad request" });
  }
}).listen(Number(PORT), () => console.log(`fake gateway on ${PUBLIC_URL}`));
