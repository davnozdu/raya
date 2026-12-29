import { DurableObject } from "cloudflare:workers";

const reply = (body, status = 200) => Response.json(body, {status, headers:{"Cache-Control":"no-store"}});
export default {
  async fetch(req, env) {
    if (req.method !== "POST" || new URL(req.url).pathname !== "/sync") return reply({}, 404);
    const auth = req.headers.get("authorization") || "";
    if (!env.TOKEN_HASH || !/^Bearer [a-f0-9]{64}$/.test(auth)) return reply({},403);
    const digest = await crypto.subtle.digest("SHA-256",new TextEncoder().encode(auth.slice(7)));
    if (!crypto.subtle.timingSafeEqual(digest, Uint8Array.from(env.TOKEN_HASH.match(/../g), h=>parseInt(h,16)))) return reply({},403);
    const size = Number(req.headers.get("content-length"));
    if (!size || size > 400000) return reply({},413);
    return env.ARCHIVE.get(env.ARCHIVE.idFromName("text-v1")).fetch(req);
  }
};

export class Archive extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    this.sql = ctx.storage.sql;
    this.sql.exec("CREATE TABLE IF NOT EXISTS entries(seq INTEGER PRIMARY KEY AUTOINCREMENT, id TEXT UNIQUE, blob TEXT NOT NULL)");
  }
  async fetch(req) {
    const data = await req.json().catch(()=>null);
    if (!data || !Number.isSafeInteger(data.after) || data.after < 0) return reply({},400);
    const sql = this.sql;
    if (data.item) {
      const {id,blob,base} = data.item;
      if (!/^[0-9a-f]{32}$/.test(id) || typeof blob !== "string" || !/^[A-Za-z0-9+/=]{36,380000}$/.test(blob) || !Number.isSafeInteger(base)) return reply({},400);
      const current = sql.exec("SELECT seq,blob FROM entries WHERE id=?",id).toArray()[0];
      if (current?.blob === blob) return reply({seq:current.seq});
      if ((current?.seq || 0) !== base) return reply({},409);
      // Leave room for deletion markers and SQLite overhead.
      if (sql.databaseSize > 900000000 && blob.length > 256) return reply({},507);
      const {seq} = sql.exec("INSERT OR REPLACE INTO entries(id,blob) VALUES(?,?) RETURNING seq",id,blob).one();
      return reply({seq});
    }
    const rows = sql.exec("SELECT seq,id,blob FROM entries WHERE seq>? ORDER BY seq LIMIT 10",data.after).toArray();
    return reply({rows});
  }
}
