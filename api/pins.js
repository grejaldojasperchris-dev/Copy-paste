export default async function handler(req, res) {
  const key = (req.query.key || req.body?.key || "").toString().trim();
  if (!key || key.length < 8) {
    return res.status(400).json({ error: "Missing or short sync key (min 8 chars)" });
  }

  const baseUrl = process.env.PIN_STORE_URL;
  const token = process.env.PIN_STORE_TOKEN;
  if (!baseUrl || !token) {
    return res.status(500).json({ error: "Storage env vars not configured" });
  }

  const redisKey = encodeURIComponent(`floatingcopy:pins:${key}`);

  if (req.method === "GET") {
    const r = await fetch(`${baseUrl}/get/${redisKey}`, {
      headers: { Authorization: `Bearer ${token}` },
    });
    const data = await r.json();
    const pins = typeof data.result === "string" ? JSON.parse(data.result) : (data.result || []);
    return res.status(200).json({ pins: Array.isArray(pins) ? pins : [] });
  }

  if (req.method === "POST") {
    const pins = Array.isArray(req.body?.pins) ? req.body.pins.slice(0, 50) : null;
    if (!pins) return res.status(400).json({ error: "pins array required" });

    const serialized = JSON.stringify(pins);
    if (serialized.length > 500_000) {
      return res.status(413).json({ error: "Payload too large" });
    }

    await fetch(`${baseUrl}/set/${redisKey}`, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${token}`,
        "Content-Type": "application/json",
      },
      body: serialized,
    });
    return res.status(200).json({ ok: true, count: pins.length });
  }

  return res.status(405).json({ error: "Method not allowed" });
}
