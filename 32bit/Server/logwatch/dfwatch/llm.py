"""Local model client (llama-server, OpenAI-compatible). AI text is only ever an addition next to raw log lines."""
import json
import urllib.request

SYSTEM = ("You help the operator of a small game server (Darkfall Infinite, Java hosts) read log excerpts. "
          "Reply in plain English, 2 to 5 short sentences. Say what the lines show, what kind of problem it probably is, "
          "and whether it needs attention. Use only what is in the lines; if you cannot tell, say so. "
          "Class names like 'ewt' are obfuscated game code - do not guess their meaning. No markdown headings.")


def available(base_url, timeout=3):
    try:
        with urllib.request.urlopen(base_url.rstrip("/") + "/health", timeout=timeout) as r:
            return r.status == 200
    except Exception as e:
        # a sleeping (unloaded) model server answers /health with 503 or a normal 200; any HTTP answer means it is up
        return hasattr(e, "code") and e.code in (200, 503)


def ask(cfg, user_text, max_tokens=400):
    c = cfg["llm"]
    body = {"model": c.get("model", "local"), "temperature": 0.2, "max_tokens": max_tokens,
            "chat_template_kwargs": {"enable_thinking": False},      # Granite otherwise spends the budget on hidden reasoning
            "messages": [{"role": "system", "content": SYSTEM}, {"role": "user", "content": user_text[:12000]}]}
    req = urllib.request.Request(c["url"].rstrip("/") + "/v1/chat/completions", data=json.dumps(body).encode(),
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=c.get("timeout_s", 180)) as r:
        data = json.load(r)
    return data["choices"][0]["message"]["content"].strip()


def summarize_alert(cfg, alert):
    text = "Alert: %s\nRule detail: %s\nCount in this cycle: %s\nRaw log lines:\n%s" % (
        alert["title"], alert["detail"], alert.get("count", 1), "\n".join(alert["evidence"]))
    return ask(cfg, text)


def summarize_digest(cfg, text):
    return ask(cfg, "Summarise the last 24 hours of this server's watcher events for the owner. "
                    "Group related items, mention counts, say what looks normal and what needs a human.\n\n" + text, max_tokens=500)
