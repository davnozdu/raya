import {spawnSync} from "node:child_process";
import {randomBytes,createHash} from "node:crypto";
import {writeFileSync,existsSync} from "node:fs";
import {dirname} from "node:path";
import {fileURLToPath} from "node:url";
const file=process.argv[2];
if (!file || existsSync(file)) throw Error("Specify a NEW private output path");
function run(args,input) {
  const r=spawnSync("npx",["--yes","wrangler",...args],{cwd:dirname(fileURLToPath(import.meta.url)),encoding:"utf8",input});
  if(r.status!==0) throw Error("Wrangler failed at "+args[0]);
  return r.stdout;
}
const host=/https:\/\/(raya-private-text\.[a-z0-9-]+\.workers\.dev)/.exec(run(["deploy"]))?.[1];
if(!host) throw Error("Worker domain unavailable");
const token=randomBytes(32).toString("hex");
writeFileSync(file,JSON.stringify({host,token,key:randomBytes(32).toString("base64")}),{mode:0o600,flag:"wx"});
run(["secret","put","TOKEN_HASH"],createHash("sha256").update(token).digest("hex"));
console.log("Archive deployed. Keep the configuration private.");
