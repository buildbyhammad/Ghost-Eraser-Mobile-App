import asyncio, hmac, html as _html, ipaddress, json, os, re, secrets, socket
import subprocess, sys, threading, time, urllib.parse, urllib.request, uuid
from collections import defaultdict, deque
from pathlib import Path
from IPython.display import display, HTML

print("1/4 Installing GhostEraser T4 dependencies...")
subprocess.run(["pkill", "-f", "cloudflared"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
subprocess.check_call([
    sys.executable, "-m", "pip", "install", "-q",
    "fastapi", "uvicorn", "python-multipart",
    "opencv-python-headless", "yt-dlp", "rapidocr-onnxruntime",
])
if not Path("/usr/local/bin/cloudflared").exists():
    urllib.request.urlretrieve(
        "https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-amd64",
        "/usr/local/bin/cloudflared",
    )
    os.chmod("/usr/local/bin/cloudflared", 0o755)

MODEL_FILE = Path("/content/ghosteraser_models/big-lama.pt")
MODEL_FILE.parent.mkdir(parents=True, exist_ok=True)
if not MODEL_FILE.exists() or MODEL_FILE.stat().st_size < 10_000_000:
    print("2/4 Downloading Big-LaMa neural model...")
    urllib.request.urlretrieve(
        "https://github.com/enesmsahin/simple-lama-inpainting/releases/download/v0.1.0/big-lama.pt",
        str(MODEL_FILE),
    )

import cv2, numpy as np, torch, uvicorn
from rapidocr_onnxruntime import RapidOCR
from fastapi import BackgroundTasks, Depends, FastAPI, File, Form, Header, HTTPException, Request, UploadFile
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse, HTMLResponse
from pydantic import BaseModel

USE_CUDA = torch.cuda.is_available()
DEVICE = torch.device("cuda" if USE_CUDA else "cpu")
GPU_NAME = torch.cuda.get_device_name(0) if USE_CUDA else "Colab CPU"
print(f"3/4 Loading Big-LaMa + RapidOCR on {GPU_NAME}...")
LAMA_MODEL = torch.jit.load(str(MODEL_FILE), map_location=DEVICE).eval()
OCR_ENGINE = RapidOCR()

SESSION_KEY = os.environ.get("GHOSTERASER_API_KEY", "").strip() or secrets.token_urlsafe(18)
WORKDIR = Path("/tmp/ghosteraser_colab_jobs").resolve()
WORKDIR.mkdir(parents=True, exist_ok=True)
JOB_RE = re.compile(r"^[0-9a-f]{32}$")
JOBS, RATES, TUNNEL_BOX = {}, defaultdict(deque), {"url": ""}

app = FastAPI(title="GhostEraser Colab T4")
app.add_middleware(CORSMiddleware, allow_origins=["*"], allow_methods=["*"], allow_headers=["*"])

def verify(request: Request, x_api_key: str = Header(default="")):
    ip = request.client.host if request.client else "unknown"
    now = time.time()
    b = RATES[ip]
    while b and now - b[0] > 60:
        b.popleft()
    if len(b) >= 180:
        raise HTTPException(429, "Rate limit exceeded")
    b.append(now)
    if not x_api_key or not hmac.compare_digest(x_api_key.strip(), SESSION_KEY):
        raise HTTPException(401, "Invalid session key")

def valid_url(u: str) -> str:
    p = urllib.parse.urlparse(u.strip())
    if p.scheme not in ("http", "https") or not p.hostname:
        raise HTTPException(400, "Blocked URL")
    if p.hostname.lower() in ("localhost", "127.0.0.1", "::1", "0.0.0.0"):
        raise HTTPException(400, "Blocked URL")
    for info in socket.getaddrinfo(p.hostname, p.port or (443 if p.scheme == "https" else 80)):
        ip = ipaddress.ip_address(info[4][0])
        if ip.is_private or ip.is_loopback or ip.is_link_local or ip.is_multicast or ip.is_reserved:
            raise HTTPException(400, "Blocked IP")
    return u.strip()

def jfile(prefix: str, jid: str) -> Path:
    if not JOB_RE.fullmatch(jid):
        raise HTTPException(400, "Bad job id")
    t = (WORKDIR / f"{prefix}_{jid}.mp4").resolve()
    if not str(t).startswith(str(WORKDIR) + os.sep):
        raise HTTPException(400, "Bad path")
    return t

def build_feather(core: np.ndarray, fpx: int) -> np.ndarray:
    if fpx <= 0:
        return (core > 127).astype(np.float32)[..., None]
    fk = max(1, int(fpx)) * 2 + 1
    outer = cv2.dilate(core, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (fk, fk)), iterations=1)
    dist = cv2.distanceTransform(cv2.bitwise_not(core), cv2.DIST_L2, 5)
    t = np.clip(1.0 - (dist / max(1.0, float(fpx))), 0.0, 1.0)
    s = np.where(core > 127, 1.0, np.where(outer > 127, t * t * (3.0 - 2.0 * t), 0.0)).astype(np.float32)
    gk = max(3, (int(fpx) // 2) * 2 + 1)
    s = np.where(core > 127, 1.0, cv2.GaussianBlur(s, (gk, gk), 0)).astype(np.float32)
    return s[..., None]

def inpaint_frame(frame, mask, model_name="lama", fpx=9, dpx=6):
    h, w = frame.shape[:2]
    core = mask
    if dpx > 0:
        dk = max(1, int(dpx)) * 2 + 1
        core = cv2.dilate(mask, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (dk, dk)), iterations=1)
    ys, xs = np.where(core > 127)
    if len(xs) == 0:
        return frame
    if fpx > 0:
        fk = max(1, int(fpx)) * 2 + 1
        outer = cv2.dilate(core, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (fk, fk)), iterations=1)
    else:
        outer = core
    if model_name in ("telea", "ns"):
        flag = cv2.INPAINT_TELEA if model_name == "telea" else cv2.INPAINT_NS
        pred = cv2.inpaint(frame, outer, max(3, int(dpx) + int(fpx // 2) + 3), flag)
        s = build_feather(core, fpx)
        return (pred.astype(np.float32) * s + frame.astype(np.float32) * (1.0 - s)).astype(np.uint8)
    pad = max(96, int(dpx) + int(fpx) + 64)
    oys, oxs = np.where(outer > 127)
    x1, y1 = max(0, int(oxs.min()) - pad), max(0, int(oys.min()) - pad)
    x2, y2 = min(w, int(oxs.max()) + pad), min(h, int(oys.max()) + pad)
    cb, cm_c, cm_o = frame[y1:y2, x1:x2], core[y1:y2, x1:x2], outer[y1:y2, x1:x2]
    ch, cw = cb.shape[:2]
    i5 = cv2.resize(cv2.cvtColor(cb, cv2.COLOR_BGR2RGB), (512, 512), interpolation=cv2.INTER_AREA)
    m5 = cv2.resize(cm_o, (512, 512), interpolation=cv2.INTER_NEAREST)
    it = torch.from_numpy(i5).permute(2, 0, 1).unsqueeze(0).float().div_(255.0).to(DEVICE)
    mt = torch.from_numpy((m5 > 127).astype(np.float32)).unsqueeze(0).unsqueeze(0).to(DEVICE)
    with torch.inference_mode():
        pr = LAMA_MODEL(it, mt)[0].detach().cpu().permute(1, 2, 0).numpy()
    if pr.max() <= 1.5:
        pr *= 255.0
    pb = cv2.resize(cv2.cvtColor(np.clip(pr, 0, 255).astype(np.uint8), cv2.COLOR_RGB2BGR), (cw, ch))
    s = build_feather(cm_c, fpx)
    out = frame.copy()
    out[y1:y2, x1:x2] = (pb.astype(np.float32) * s + cb.astype(np.float32) * (1.0 - s)).astype(np.uint8)
    return out

def iou(a, b):
    ix1, iy1 = max(a[0], b[0]), max(a[1], b[1])
    ix2, iy2 = min(a[2], b[2]), min(a[3], b[3])
    inter = max(0.0, ix2 - ix1) * max(0.0, iy2 - iy1)
    if inter <= 0:
        return 0.0
    return inter / max(1e-6, (a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - inter)

def detect_worker(jid, ip):
    try:
        cap = cv2.VideoCapture(str(ip))
        fps = cap.get(cv2.CAP_PROP_FPS) or 30.0
        w, h, tot = max(1, int(cap.get(3))), max(1, int(cap.get(4))), max(1, int(cap.get(7)))
        dur_ms = int((tot / fps) * 1000.0)
        step = max(1, int(round(fps * 0.28)))
        sids = list(range(0, tot, step))
        if len(sids) > 60:
            sids = [int(i * (tot - 1) / 59) for i in range(60)]
        tracks, gap_ms = [], int((step / fps) * 1000.0 * 2.6) + 600
        for s_idx, f_idx in enumerate(sids):
            cap.set(cv2.CAP_PROP_POS_FRAMES, f_idx)
            ok, fr = cap.read()
            if not ok:
                continue
            tms = int((f_idx / fps) * 1000.0)
            ocr_out, _ = OCR_ENGINE(fr)
            for item in (ocr_out or []):
                bbox, text, conf = item[0], str(item[1]).strip(), float(item[2])
                if conf < 0.35 or not text:
                    continue
                xs, ys = [pt[0] for pt in bbox], [pt[1] for pt in bbox]
                l, t = max(0.0, (min(xs) / w) - 0.012), max(0.0, (min(ys) / h) - 0.012)
                r, b = min(1.0, (max(xs) / w) + 0.012), min(1.0, (max(ys) / h) + 0.012)
                if r - l < 0.018 or b - t < 0.012:
                    continue
                matched = None
                for tr in tracks:
                    cy_d = abs(((t + b) * 0.5) - ((tr["box"][1] + tr["box"][3]) * 0.5))
                    cx_d = abs(((l + r) * 0.5) - ((tr["box"][0] + tr["box"][2]) * 0.5))
                    if tms - tr["end_ms"] <= gap_ms and (iou((l, t, r, b), tr["box"]) > 0.18 or (cy_d < 0.045 and cx_d < 0.14)):
                        matched = tr
                        break
                if matched:
                    ob = matched["box"]
                    matched["box"] = (min(ob[0], l), min(ob[1], t), max(ob[2], r), max(ob[3], b))
                    matched["end_ms"] = min(dur_ms, tms + int((step / fps) * 1000.0) + 160)
                    if len(text) > len(matched["label"]):
                        matched["label"] = text[:28]
                else:
                    tracks.append({
                        "label": text[:28], "box": (l, t, r, b),
                        "start_ms": max(0, tms - 160),
                        "end_ms": min(dur_ms, tms + int((step / fps) * 1000.0) + 160),
                    })
            prog = round(0.08 + 0.88 * ((s_idx + 1) / max(1, len(sids))), 2)
            JOBS[jid] = {"job_id": jid, "status": "processing", "progress": prog,
                         "stage": f"RapidOCR {s_idx + 1}/{len(sids)}..."}
        cap.release()
        tracks.sort(key=lambda tr: (tr["start_ms"], tr["box"][1]))
        masks = [
            {"label": tr["label"], "x": round(tr["box"][0], 4), "y": round(tr["box"][1], 4),
             "w": round(max(0.04, tr["box"][2] - tr["box"][0]), 4),
             "h": round(max(0.028, tr["box"][3] - tr["box"][1]), 4),
             "start_ms": int(tr["start_ms"]), "end_ms": int(max(tr["start_ms"] + 300, tr["end_ms"]))}
            for tr in tracks[:40]
        ]
        JOBS[jid] = {"job_id": jid, "status": "done", "progress": 1.0,
                     "stage": f"Found {len(masks)} text tracks", "masks": masks}
    except Exception as ex:
        JOBS[jid] = {"job_id": jid, "status": "error", "error": f"Colab OCR failed: {str(ex)[:90]}"}
    finally:
        ip.unlink(missing_ok=True)

BRIDGE_HTML = """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Connect GhostEraser</title></head>
<body style="margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;
background:#070506;color:#FAF3F5;font-family:system-ui,sans-serif;padding:20px;box-sizing:border-box">
<div style="max-width:420px;width:100%;background:#170B10;border:1px solid #F48FB1;
border-radius:22px;padding:24px;text-align:center">
<div style="font-size:12px;color:#34D399;font-weight:700;margin-bottom:8px">COLAB {gpu} LIVE</div>
<h2 style="margin:0 0 16px;font-size:20px">Connect GhostEraser</h2>
<a href="{il}" style="display:block;background:#D93B68;color:#fff;padding:14px;border-radius:999px;
text-decoration:none;font-weight:700;margin-bottom:10px">Open GhostEraser App</a>
<a href="{dl}" style="display:block;background:#241119;border:1px solid #F48FB1;color:#FAF3F5;
padding:12px;border-radius:999px;text-decoration:none;font-weight:600;margin-bottom:10px">Direct App Link</a>
<button id="cp" onclick="cpL()" style="width:100%;background:#2E2214;border:1px solid #F2C98A;
color:#F2C98A;padding:12px;border-radius:999px;font-weight:700;cursor:pointer">Copy Connect Link</button>
<input id="lk" readonly value="{dl}" style="width:100%;margin-top:12px;padding:9px;border-radius:10px;
border:1px solid #3A1E2A;background:#070506;color:#A88E97;font-size:11px;box-sizing:border-box"/>
</div><script>
function cpL(){{var i=document.getElementById("lk"),b=document.getElementById("cp");i.select();
if(navigator.clipboard){{navigator.clipboard.writeText(i.value).then(function(){{b.innerText="Copied!";}}).catch(
function(){{document.execCommand("copy");b.innerText="Copied!";}});}}
else{{document.execCommand("copy");b.innerText="Copied!";}}}}
setTimeout(function(){{window.location.href={dl_js};}},250);
</script></body></html>"""

CARD_HTML = """<div style="background:#170B10;border:1px solid #F48FB1;border-radius:18px;padding:18px;
color:#FAF2F4;font-family:sans-serif;max-width:500px">
<h3 style="margin:0 0 12px">GhostEraser • {gpu} Live</h3>
<div style="display:flex;flex-wrap:wrap;gap:10px;margin-bottom:12px">
<a href="{bridge}" target="_blank" rel="noopener noreferrer" style="display:inline-block;
background:#D93B68;color:#fff;padding:12px 20px;border-radius:999px;text-decoration:none;
font-weight:700">Connect GhostEraser App</a>
<button id="gecp" onclick="geCopy()" style="background:#2E2214;border:1px solid #F2C98A;
color:#F2C98A;padding:12px 16px;border-radius:999px;font-weight:700;cursor:pointer">Copy Link</button>
</div>
<input id="gelk" readonly value="{dl}" style="width:100%;padding:8px;border-radius:10px;
border:1px solid #3A1E2A;background:#070506;color:#FAF2F4;font-size:11px;box-sizing:border-box"/>
<p style="font-size:12px;color:#B8A1AA;margin:8px 0 0;word-break:break-all">
Tunnel: {pub}<br>Key: {key}</p>
<script>function geCopy(){{var i=document.getElementById("gelk"),b=document.getElementById("gecp");
i.select();if(navigator.clipboard){{navigator.clipboard.writeText(i.value).then(function(){{
b.innerText="Copied!";}}).catch(function(){{document.execCommand("copy");b.innerText="Copied!";}});}}
else{{document.execCommand("copy");b.innerText="Copied!";}}}}</script></div>"""

class ExtReq(BaseModel):
    url: str

@app.get("/health")
def health():
    return {"status": "ok", "gpu": f"Colab {GPU_NAME}", "engine": "GhostEraser LaMa + RapidOCR",
            "capabilities": ["detect", "erase", "extract", "models", "feather", "trim"]}

@app.get("/connect", response_class=HTMLResponse)
def connect_bridge(request: Request, key: str = ""):
    base = (TUNNEL_BOX["url"] or str(request.base_url)).rstrip("/")
    if base.startswith("http://") and "trycloudflare.com" in base:
        base = "https://" + base[7:]
    use_key = key.strip() or SESSION_KEY
    q = f"url={urllib.parse.quote(base, safe='')}&key={urllib.parse.quote(use_key, safe='')}"
    dl = f"ghosteraser://connect?{q}"
    il = f"intent://connect?{q}#Intent;scheme=ghosteraser;package=com.aistudio.ghosteraser.kxmzqv;end"
    return HTMLResponse(BRIDGE_HTML.format(
        gpu=_html.escape(GPU_NAME, quote=True),
        dl=_html.escape(dl, quote=True),
        il=_html.escape(il, quote=True),
        dl_js=json.dumps(dl),
    ))

@app.get("/api/verify", dependencies=[Depends(verify)])
def verify_ep():
    return health()

@app.post("/api/extract", dependencies=[Depends(verify)])
def extract(req: ExtReq):
    su = valid_url(req.url)
    p = subprocess.run(["yt-dlp", "--no-playlist", "-f", "best[ext=mp4]/best",
                        "--dump-single-json", "--no-warnings", "--", su],
                       capture_output=True, text=True, timeout=45)
    if p.returncode != 0 or not p.stdout.strip():
        raise HTTPException(422, "Extract failed")
    info = json.loads(p.stdout)
    d = info.get("url")
    if not d:
        mp4s = [f for f in (info.get("formats") or [])
                if f.get("url") and f.get("ext") == "mp4" and f.get("vcodec") != "none"]
        if mp4s:
            d = mp4s[-1]["url"]
    if not d:
        raise HTTPException(422, "No stream")
    return {"title": info.get("title") or "Video", "media_url": d,
            "headers": info.get("http_headers") or {}, "ext": info.get("ext") or "mp4"}

@app.post("/api/detect", dependencies=[Depends(verify)])
async def detect(bt: BackgroundTasks, video: UploadFile = File(...)):
    jid = uuid.uuid4().hex
    ip = jfile("det", jid)
    tot = 0
    with open(ip, "wb") as f:
        while True:
            c = await video.read(1048576)
            if not c:
                break
            tot += len(c)
            if tot > 150 * 1024 * 1024:
                f.close()
                ip.unlink(missing_ok=True)
                raise HTTPException(413, "150MB limit")
            f.write(c)
    JOBS[jid] = {"job_id": jid, "status": "processing", "progress": 0.06, "stage": "Queued on RapidOCR..."}
    bt.add_task(detect_worker, jid, ip)
    return JOBS[jid]

def erase_worker(jid, ip, masks, op, model_name, fpx, dpx, ts_ms, te_ms):
    rp = jfile("raw", jid)
    try:
        cap = cv2.VideoCapture(str(ip))
        fps = cap.get(cv2.CAP_PROP_FPS) or 30.0
        w, h, tot = int(cap.get(3)), int(cap.get(4)), max(1, int(cap.get(7)))
        dur_ms = (tot / fps) * 1000.0
        ts = max(0.0, float(ts_ms))
        te = dur_ms if te_ms <= 0 else min(dur_ms, float(te_ms))
        if te <= ts + 200.0:
            ts, te = 0.0, dur_ms
        wr = cv2.VideoWriter(str(rp), cv2.VideoWriter_fourcc(*"mp4v"), fps, (w, h))
        i = 0
        while True:
            ok, fr = cap.read()
            if not ok:
                break
            tms = (i / fps) * 1000.0
            if ts - 1.0 <= tms <= te + 1.0:
                mk = None
                for m in masks:
                    if float(m.get("start_ms", 0)) <= tms <= float(m.get("end_ms", 0)):
                        if mk is None:
                            mk = np.zeros((h, w), dtype=np.uint8)
                        x1, y1 = max(0, int(float(m["x"]) * w)), max(0, int(float(m["y"]) * h))
                        x2 = min(w, int((float(m["x"]) + float(m["w"])) * w))
                        y2 = min(h, int((float(m["y"]) + float(m["h"])) * h))
                        cv2.rectangle(mk, (x1, y1), (x2, y2), 255, -1)
                if mk is not None:
                    fr = inpaint_frame(fr, mk, model_name, fpx, dpx)
                wr.write(fr)
            i += 1
            if i % 6 == 0 or i == tot:
                JOBS[jid] = {"job_id": jid, "status": "processing", "progress": round(0.1 + 0.78 * (i / tot), 2),
                             "stage": f"Cleaning {i}/{tot} ({model_name.upper()})..."}
        cap.release()
        wr.release()
        JOBS[jid] = {"job_id": jid, "status": "processing", "progress": 0.91, "stage": "Encoding HD MP4..."}
        ff = ["ffmpeg", "-y", "-i", str(rp)]
        if ts > 50.0 or te < dur_ms - 50.0:
            ff += ["-ss", f"{ts / 1000.0:.3f}", "-to", f"{te / 1000.0:.3f}"]
        ff += ["-i", str(ip), "-map", "0:v:0", "-map", "1:a?", "-c:v", "libx264", "-preset", "fast",
               "-crf", "20", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", "-movflags", "+faststart", str(op)]
        subprocess.run(ff, check=True, capture_output=True)
        JOBS[jid] = {"job_id": jid, "status": "done", "progress": 1.0, "stage": "Cleaned",
                     "download_url": f"/api/jobs/{jid}/result"}
    except Exception as ex:
        JOBS[jid] = {"job_id": jid, "status": "error", "error": f"Colab render failed: {str(ex)[:90]}"}
    finally:
        for p in (rp, ip):
            p.unlink(missing_ok=True)

@app.post("/api/erase", dependencies=[Depends(verify)])
async def erase(bt: BackgroundTasks, video: UploadFile = File(...), masks_json: str = Form(...),
                model: str = Form("lama"), feather_px: int = Form(9), dilate_px: int = Form(6),
                trim_start_ms: int = Form(0), trim_end_ms: int = Form(0)):
    jid = uuid.uuid4().hex
    ip, op = jfile("in", jid), jfile("out", jid)
    tot = 0
    with open(ip, "wb") as f:
        while True:
            c = await video.read(1048576)
            if not c:
                break
            tot += len(c)
            if tot > 150 * 1024 * 1024:
                f.close()
                ip.unlink(missing_ok=True)
                raise HTTPException(413, "150MB limit")
            f.write(c)
    masks = json.loads(masks_json)
    if not isinstance(masks, list) or len(masks) > 64:
        ip.unlink(missing_ok=True)
        raise HTTPException(400, "Bad masks")
    sm = model.lower() if model.lower() in ("lama", "telea", "ns") else "lama"
    JOBS[jid] = {"job_id": jid, "status": "processing", "progress": 0.05, "stage": f"Queued ({sm.upper()})..."}
    bt.add_task(erase_worker, jid, ip, masks, op, sm, max(0, min(30, int(feather_px))),
                max(0, min(24, int(dilate_px))), max(0, int(trim_start_ms)), max(0, int(trim_end_ms)))
    return JOBS[jid]

@app.get("/api/jobs/{jid}", dependencies=[Depends(verify)])
def jstatus(jid: str):
    if not JOB_RE.fullmatch(jid) or jid not in JOBS:
        raise HTTPException(404, "Not found")
    return JOBS[jid]

@app.get("/api/jobs/{jid}/result", dependencies=[Depends(verify)])
def jres(jid: str):
    op = jfile("out", jid)
    if not op.exists():
        raise HTTPException(404, "Not ready")
    return FileResponse(str(op), media_type="video/mp4", filename=f"ghosteraser_{jid}.mp4")

sock = socket.socket()
sock.bind(("127.0.0.1", 0))
PORT = sock.getsockname()[1]
sock.close()

def _run_api():
    loop = asyncio.new_event_loop()
    asyncio.set_event_loop(loop)
    cfg = uvicorn.Config(app, host="127.0.0.1", port=PORT, log_level="warning")
    srv = uvicorn.Server(cfg)
    srv.install_signal_handlers = lambda: None
    loop.run_until_complete(srv.serve())

threading.Thread(target=_run_api, daemon=True).start()
api_ready = False
for _ in range(40):
    try:
        with urllib.request.urlopen(f"http://127.0.0.1:{PORT}/health", timeout=2) as r:
            if r.status == 200:
                api_ready = True
                break
    except Exception:
        time.sleep(0.3)
if not api_ready:
    raise RuntimeError("Local FastAPI server failed to boot")

print(f"4/4 FastAPI live on :{PORT} — opening Cloudflare HTTPS tunnel...")
tp = subprocess.Popen(
    ["/usr/local/bin/cloudflared", "tunnel", "--url", f"http://127.0.0.1:{PORT}",
     "--protocol", "http2", "--no-autoupdate"],
    stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1,
)
pub_box = {"url": None}
def _drain():
    for line in tp.stdout:
        if pub_box["url"] is None:
            m = re.search(r"https://[a-zA-Z0-9-]+\.trycloudflare\.com", line)
            if m:
                pub_box["url"] = m.group(0)
threading.Thread(target=_drain, daemon=True).start()
for _ in range(60):
    if pub_box["url"]:
        break
    time.sleep(0.5)
pub = pub_box["url"]
if pub:
    TUNNEL_BOX["url"] = pub
    for _ in range(30):
        try:
            with urllib.request.urlopen(f"{pub}/health", timeout=4) as r:
                if r.status == 200:
                    break
        except Exception:
            time.sleep(1.0)
    q = f"url={urllib.parse.quote(pub, safe='')}&key={urllib.parse.quote(SESSION_KEY, safe='')}"
    dl = f"ghosteraser://connect?{q}"
    bridge = f"{pub}/connect?key={urllib.parse.quote(SESSION_KEY, safe='')}"
    display(HTML(CARD_HTML.format(
        gpu=_html.escape(GPU_NAME, quote=True),
        bridge=_html.escape(bridge, quote=True),
        dl=_html.escape(dl, quote=True),
        pub=_html.escape(pub, quote=True),
        key=_html.escape(SESSION_KEY, quote=True),
    )))
    print(f"\nCONNECT LINK: {bridge}\nAPP LINK: {dl}\nKEEP THIS TAB OPEN WHILE USING GHOSTERASER.")
    while tp.poll() is None:
        time.sleep(15)
else:
    print("Could not start Cloudflare tunnel. Please re-run this cell.")
