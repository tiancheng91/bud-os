"use strict";
const byId = id => document.getElementById(id);
const code = byId("code"), secret = byId("secret"), send = byId("send");
const statusText = message => { byId("result").textContent = message; };
function clean() { secret.value = code.value = ""; }
window.addEventListener("pagehide", clean);
send.onclick = async () => {
  if (!/^[0-9]{6}$/.test(code.value)) return statusText("请输入设备上的六位配对码。");
  if (!/^[!-~]{12,1024}$/.test(secret.value.trim())) return statusText("请检查密钥长度及空格。");
  if (!window.nacl || !window.crypto || !crypto.getRandomValues)
    return statusText("浏览器不支持加密，请换用系统浏览器。");
  send.disabled = true;
  const pin = code.value;
  const key = Uint8Array.from(secret.value.trim(), c => c.charCodeAt(0));
  clean();
  statusText("正在发送…");
  try {
    const response = await fetch("/public", {cache:"no-store"});
    if (!response.ok) throw Error();
    const peer = new Uint8Array(await response.arrayBuffer());
    const pair = nacl.box.keyPair(), nonce = nacl.randomBytes(24);
    const cipher = nacl.box(key, nonce, peer, pair.secretKey);
    pair.secretKey.fill(0);
    const receipt = Array.from(nacl.hash(key).slice(0,4), n => ("0"+n.toString(16)).slice(-2)).join("");
    key.fill(0);
    const body = new Uint8Array(56+cipher.length);
    body.set(pair.publicKey); body.set(nonce,32); body.set(cipher,56);
    const r = await fetch("/key", {method:"POST", body,
      headers:{"Content-Type":"application/octet-stream","X-Bud-Code":pin}});
    if (r.status === 202) {
      byId("fields").hidden = true;
      statusText("核对码 " + receipt + "。请在芽芽上核对并点「确认保存」。");
      return;
    }
    statusText(r.status === 403 ? "配对失败，请核对设备上的配对码。" : "未接收，请检查设备或重新开启配置。");
  } catch (_) {
    statusText("请检查设备是否收到密钥，未收到请重新开启配置。");
  } finally {
    key.fill(0);
    send.disabled = false;
  }
};
