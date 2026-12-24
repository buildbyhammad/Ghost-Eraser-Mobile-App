import asyncio, difflib, hmac, html as _html, ipaddress, json, os, re, secrets, socket
import subprocess, sys, threading, time, urllib.parse, urllib.request, uuid
from collections import defaultdict, deque
from pathlib import Path
from IPython.display import display, HTML

def _log(msg: str):
    ts = time.strftime("%H:%M:%S")
    print(f"[{ts}] [GhostEraser] {msg}", flush=True)

_log("1/4 Installing GhostEraser T4 dependencies...")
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
    _log("2/4 Downloading Big-LaMa neural model...")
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
_log(f"3/4 Loading Big-LaMa + RapidOCR on {GPU_NAME} (CUDA={USE_CUDA})...")
LAMA_MODEL = torch.jit.load(str(MODEL_FILE), map_location=DEVICE).eval()
if USE_CUDA:
    # Warm up TorchScript CUDA kernels once so first video frame runs at full T4 speed
    with torch.inference_mode():
        _w_img = torch.zeros((1, 3, 512, 512), dtype=torch.float32, device=DEVICE)
        _w_msk = torch.zeros((1, 1, 512, 512), dtype=torch.float32, device=DEVICE)
        _ = LAMA_MODEL(_w_img, _w_msk)
        torch.cuda.synchronize()
    vram_mb = torch.cuda.memory_allocated() / (1024 * 1024)
    _log(f"Big-LaMa warmed up on {GPU_NAME} ({vram_mb:.0f} MB VRAM active)")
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
    if len(b) >= 240:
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

def probe_video_rotation(path: Path):
    """Return (coded_w, coded_h, rotation_cw_deg) using ffprobe so portrait mobile clips align 1:1 with ExoPlayer."""
    try:
        cmd = [
            "ffprobe", "-v", "error", "-select_streams", "v:0",
            "-show_entries", "stream=width,height:stream_tags=rotate:stream_side_data=rotation",
            "-of", "json", str(path),
        ]
        res = subprocess.run(cmd, capture_output=True, text=True, timeout=12)
        if res.returncode != 0 or not res.stdout.strip():
            return 0, 0, 0
        data = json.loads(res.stdout)
        streams = data.get("streams") or []
        if not streams:
            return 0, 0, 0
        st = streams[0]
        cw = int(st.get("width") or 0)
        ch = int(st.get("height") or 0)
        rot = 0
        tags = st.get("tags") or {}
        if "rotate" in tags:
            rot = int(float(tags["rotate"])) % 360
        else:
            for sd in (st.get("side_data_list") or []):
                if "rotation" in sd:
                    # ffprobe displaymatrix rotation is CCW negative for 90deg CW mobile videos
                    rot = (-int(float(sd["rotation"]))) % 360
                    break
        return cw, ch, rot
    except Exception:
        return 0, 0, 0

def determine_manual_rotation(frame_shape, coded_w: int, coded_h: int, rot_cw: int) -> int:
    """If OpenCV did not auto-rotate a rotated mobile clip, return the clockwise rotation to apply manually."""
    if rot_cw not in (90, 180, 270):
        return 0
    fh, fw = frame_shape[:2]
    if rot_cw in (90, 270) and coded_w > 0 and coded_h > 0:
        # Already upright if OpenCV swapped width/height to match display orientation
        if fw == coded_h and fh == coded_w:
            return 0
        if fw == coded_w and fh == coded_h:
            return rot_cw
    return 0

def apply_rotation(frame: np.ndarray, rot_cw: int) -> np.ndarray:
    if rot_cw == 90:
        return cv2.rotate(frame, cv2.ROTATE_90_CLOCKWISE)
    if rot_cw == 270:
        return cv2.rotate(frame, cv2.ROTATE_90_COUNTERCLOCKWISE)
    if rot_cw == 180:
        return cv2.rotate(frame, cv2.ROTATE_180)
    return frame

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

def inpaint_patch_lama(patch_bgr: np.ndarray, core_patch: np.ndarray, outer_patch: np.ndarray, fpx: int) -> np.ndarray:
    ch, cw = patch_bgr.shape[:2]
    i5 = cv2.resize(cv2.cvtColor(patch_bgr, cv2.COLOR_BGR2RGB), (512, 512), interpolation=cv2.INTER_AREA)
    m5 = cv2.resize(outer_patch, (512, 512), interpolation=cv2.INTER_NEAREST)
    it = torch.from_numpy(i5).permute(2, 0, 1).unsqueeze(0).float().div_(255.0).to(DEVICE)
    mt = torch.from_numpy((m5 > 127).astype(np.float32)).unsqueeze(0).unsqueeze(0).to(DEVICE)
    with torch.inference_mode():
        pr = LAMA_MODEL(it, mt)[0].detach().cpu().permute(1, 2, 0).numpy()
    if pr.max() <= 1.5:
        pr *= 255.0
    pb = cv2.resize(cv2.cvtColor(np.clip(pr, 0, 255).astype(np.uint8), cv2.COLOR_RGB2BGR), (cw, ch), interpolation=cv2.INTER_CUBIC)
    s = build_feather(core_patch, fpx)
    return (pb.astype(np.float32) * s + patch_bgr.astype(np.float32) * (1.0 - s)).astype(np.uint8)

def inpaint_frame(frame, mask, model_name="lama", fpx=9, dpx=6):
    h, w = frame.shape[:2]
    core = mask
    if dpx > 0:
        dk = max(1, int(dpx)) * 2 + 1
        core = cv2.dilate(mask, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (dk, dk)), iterations=1)
    if not np.any(core > 127):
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

    # Local connected-component patch reconstruction: preserves crisp HD detail
    # even when a top watermark and bottom caption are erased on the same frame!
    num_labels, labels, stats, _ = cv2.connectedComponentsWithStats((outer > 127).astype(np.uint8), connectivity=8)
    out = frame.copy()
    pad = max(84, int(dpx) + int(fpx) + 56)
    for lbl in range(1, num_labels):
        cx = int(stats[lbl, cv2.CC_STAT_LEFT])
        cy = int(stats[lbl, cv2.CC_STAT_TOP])
        bw = int(stats[lbl, cv2.CC_STAT_WIDTH])
        bh = int(stats[lbl, cv2.CC_STAT_HEIGHT])
        if bw <= 1 or bh <= 1:
            continue
        x1, y1 = max(0, cx - pad), max(0, cy - pad)
        x2, y2 = min(w, cx + bw + pad), min(h, cy + bh + pad)
        comp_outer = np.where(labels[y1:y2, x1:x2] == lbl, 255, 0).astype(np.uint8)
        comp_core = cv2.bitwise_and(core[y1:y2, x1:x2], comp_outer)
        if not np.any(comp_core > 127):
            comp_core = comp_outer
        out[y1:y2, x1:x2] = inpaint_patch_lama(out[y1:y2, x1:x2], comp_core, comp_outer, fpx)
    return out

def iou(a, b):
    ix1, iy1 = max(a[0], b[0]), max(a[1], b[1])
    ix2, iy2 = min(a[2], b[2]), min(a[3], b[3])
    inter = max(0.0, ix2 - ix1) * max(0.0, iy2 - iy1)
    if inter <= 0:
        return 0.0
    return inter / max(1e-6, (a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - inter)

def norm_ocr_text(text: str) -> str:
    return re.sub(r"[^a-z0-9]+", "", text.lower())

def text_similarity(a: str, b: str) -> float:
    if not a or not b:
        return 0.0
    if a == b:
        return 1.0
    if a in b or b in a:
        return min(len(a), len(b)) / max(len(a), len(b))
    return difflib.SequenceMatcher(None, a, b).ratio()

def merge_same_line_boxes(dets):
    """Merge tightly adjacent word boxes on the exact same horizontal caption line."""
    if len(dets) <= 1:
        return dets
    dets.sort(key=lambda d: (round((d["box"][1] + d["box"][3]) * 20), d["box"][0]))
    merged = []
    for d in dets:
        placed = False
        dl, dt, dr, db = d["box"]
        dcy, dh = (dt + db) * 0.5, (db - dt)
        for m in merged:
            ml, mt, mr, mb = m["box"]
            mcy, mh = (mt + mb) * 0.5, (mb - mt)
            same_row = abs(dcy - mcy) <= max(dh, mh) * 0.45 and min(db, mb) - max(dt, mt) > min(dh, mh) * 0.45
            horiz_gap = max(dl - mr, ml - dr)
            if same_row and horiz_gap <= max(0.028, min(dh, mh) * 0.9):
                m["box"] = (min(ml, dl), min(mt, dt), max(mr, dr), max(mb, db))
                m["text"] = f'{m["text"]} {d["text"]}'.strip()
                m["norm"] = norm_ocr_text(m["text"])
                m["conf"] = max(m["conf"], d["conf"])
                placed = True
                break
        if not placed:
            merged.append(dict(d))
    return merged

def detect_worker(jid, ip):
    t0 = time.time()
    try:
        coded_w, coded_h, rot_cw = probe_video_rotation(ip)
        cap = cv2.VideoCapture(str(ip))
        if hasattr(cv2, "CAP_PROP_ORIENTATION_AUTO"):
            cap.set(cv2.CAP_PROP_ORIENTATION_AUTO, 1)
        fps = cap.get(cv2.CAP_PROP_FPS) or 30.0
        if fps <= 1.0 or fps > 240.0:
            fps = 30.0
        est_tot = max(1, int(cap.get(cv2.CAP_PROP_FRAME_COUNT)))
        est_dur_ms = int((est_tot / fps) * 1000.0)
        # Sequential frame sampling at ~5.5 fps (every ~180ms), capped at 140 samples for fast accuracy
        step = max(1, int(round(fps * 0.18)))
        if est_tot / step > 140:
            step = max(1, int(round(est_tot / 140.0)))
        step_ms = (step / fps) * 1000.0
        max_gap_ms = int(step_ms * 2.3) + 220

        _log(f"[Detect {jid[:8]}] Starting RapidOCR sequential scan (est {est_tot} frames @ {fps:.1f}fps, stride={step}, rot={rot_cw})")

        tracks = []
        manual_rot = None
        frame_idx = 0
        sampled_count = 0
        expected_samples = max(1, (est_tot + step - 1) // step)
        last_tms = 0.0
        w, h = 1, 1
        last_log_pct = -1

        while True:
            ok = cap.grab()
            if not ok:
                break
            if frame_idx % step == 0:
                ok_ret, fr = cap.retrieve()
                if not ok_ret or fr is None:
                    frame_idx += 1
                    continue
                if manual_rot is None:
                    manual_rot = determine_manual_rotation(fr.shape, coded_w, coded_h, rot_cw)
                    if manual_rot:
                        _log(f"[Detect {jid[:8]}] Applying {manual_rot}deg CW orientation fix to match Android ExoPlayer")
                if manual_rot:
                    fr = apply_rotation(fr, manual_rot)
                h, w = fr.shape[:2]

                pos_ms = float(cap.get(cv2.CAP_PROP_POS_MSEC))
                fallback_ms = (frame_idx / fps) * 1000.0
                tms = pos_ms if (pos_ms > 0.0 and pos_ms >= last_tms - 50.0) else fallback_ms
                last_tms = max(last_tms, tms)

                ocr_out, _ = OCR_ENGINE(fr)
                frame_dets = []
                for item in (ocr_out or []):
                    bbox, raw_text, conf = item[0], str(item[1]).strip(), float(item[2])
                    clean_text = re.sub(r"\s+", " ", raw_text).strip()
                    ntext = norm_ocr_text(clean_text)
                    if conf < 0.52 or len(ntext) == 0:
                        continue
                    xs, ys = [float(pt[0]) for pt in bbox], [float(pt[1]) for pt in bbox]
                    l = max(0.0, (min(xs) / w) - 0.008)
                    t = max(0.0, (min(ys) / h) - 0.006)
                    r = min(1.0, (max(xs) / w) + 0.008)
                    b = min(1.0, (max(ys) / h) + 0.006)
                    bw, bh = r - l, b - t
                    if bw < 0.015 or bh < 0.010 or bh > 0.45:
                        continue
                    frame_dets.append({"text": clean_text, "norm": ntext, "conf": conf, "box": (l, t, r, b)})

                frame_dets = merge_same_line_boxes(frame_dets)

                used_track_ids = set()
                for det in frame_dets:
                    l, t, r, b = det["box"]
                    dcy = (t + b) * 0.5
                    best_tr = None
                    best_score = -1.0
                    for idx_tr, tr in enumerate(tracks):
                        if idx_tr in used_track_ids:
                            continue
                        if tms - tr["last_ms"] > max_gap_ms:
                            continue
                        tb = tr["last_box"]
                        tcy = (tb[1] + tb[3]) * 0.5
                        ov = iou((l, t, r, b), tb)
                        # Horizontal overlap ratio for slightly growing/shrinking subtitles
                        h_inter = max(0.0, min(r, tb[2]) - max(l, tb[0]))
                        h_union = max(1e-5, max(r, tb[2]) - min(l, tb[0]))
                        h_ov = h_inter / h_union
                        spatial_ok = (ov >= 0.22) or (abs(dcy - tcy) < 0.036 and h_ov >= 0.32)
                        if not spatial_ok:
                            continue
                        sim = text_similarity(det["norm"], tr["norm"])
                        # Require real text similarity so changing captions at the same Y become separate timed tracks!
                        if sim < 0.48:
                            continue
                        score = sim * 0.65 + max(ov, h_ov * 0.5) * 0.35
                        if score > best_score:
                            best_score = score
                            best_tr = (idx_tr, tr)

                    if best_tr is not None:
                        idx_tr, tr = best_tr
                        used_track_ids.add(idx_tr)
                        tr["boxes"].append((l, t, r, b))
                        tr["last_box"] = (l, t, r, b)
                        tr["last_ms"] = tms
                        tr["max_conf"] = max(tr["max_conf"], det["conf"])
                        if len(det["text"]) > len(tr["label"]) and det["conf"] >= tr["max_conf"] - 0.12:
                            tr["label"] = det["text"][:28]
                            tr["norm"] = det["norm"]
                    else:
                        tracks.append({
                            "label": det["text"][:28],
                            "norm": det["norm"],
                            "boxes": [(l, t, r, b)],
                            "last_box": (l, t, r, b),
                            "first_ms": tms,
                            "last_ms": tms,
                            "max_conf": det["conf"],
                        })

                sampled_count += 1
                prog = round(0.08 + 0.88 * min(1.0, sampled_count / expected_samples), 2)
                JOBS[jid] = {
                    "job_id": jid, "status": "processing", "progress": prog,
                    "stage": f"Colab RapidOCR · {sampled_count}/{expected_samples} ({len(tracks)} tracks)",
                }
                pct = int(prog * 100)
                if pct >= last_log_pct + 20:
                    last_log_pct = pct
                    _log(f"[Detect {jid[:8]}] Sample {sampled_count}/{expected_samples} ({pct}%) · {w}x{h} · {len(tracks)} candidate tracks")
            frame_idx += 1

        cap.release()
        actual_dur_ms = max(est_dur_ms, int((frame_idx / fps) * 1000.0), int(last_tms))
        half_step = int(step_ms * 0.55)

        final_tracks = []
        for tr in tracks:
            # Drop 1-frame ghost false positives unless very high confidence real text
            if len(tr["boxes"]) < 2 and not (tr["max_conf"] >= 0.82 and len(tr["norm"]) >= 3):
                continue
            arr = np.array(tr["boxes"], dtype=np.float32)
            # Robust tight bounds: 10th percentile min / 90th percentile max avoids single-frame outlier stretch
            bl = float(np.percentile(arr[:, 0], 10))
            bt = float(np.percentile(arr[:, 1], 10))
            br = float(np.percentile(arr[:, 2], 90))
            bb = float(np.percentile(arr[:, 3], 90))
            s_ms = max(0, int(tr["first_ms"]) - half_step)
            e_ms = min(actual_dur_ms, int(tr["last_ms"]) + half_step)
            if e_ms - s_ms < 250:
                e_ms = min(actual_dur_ms, s_ms + 300)
            final_tracks.append({
                "label": tr["label"],
                "x": round(bl, 4),
                "y": round(bt, 4),
                "w": round(max(0.035, br - bl), 4),
                "h": round(max(0.022, bb - bt), 4),
                "start_ms": int(s_ms),
                "end_ms": int(max(s_ms + 250, e_ms)),
            })

        final_tracks.sort(key=lambda m: (m["start_ms"], m["y"]))
        masks = final_tracks[:40]
        elapsed = time.time() - t0
        _log(f"[Detect {jid[:8]}] DONE in {elapsed:.1f}s -> {len(masks)} accurate timed tracks:")
        for m in masks[:10]:
            _log(f"   • '{m['label']}' [{m['start_ms']}ms..{m['end_ms']}ms] box=({m['x']},{m['y']},{m['w']}x{m['h']})")

        JOBS[jid] = {
            "job_id": jid, "status": "done", "progress": 1.0,
            "stage": f"Found {len(masks)} timed text tracks", "masks": masks,
        }
    except Exception as ex:
        _log(f"[Detect {jid[:8]}] ERROR: {ex}")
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
<a href="{dl}" style="display:block;background:#D93B68;color:#fff;padding:14px;border-radius:999px;
text-decoration:none;font-weight:700;margin-bottom:10px">Open GhostEraser App</a>
<a href="{il}" style="display:block;background:#241119;border:1px solid #F48FB1;color:#FAF3F5;
padding:12px;border-radius:999px;text-decoration:none;font-weight:600;margin-bottom:10px">Android Intent Link</a>
<button id="cp" onclick="cpL()" style="width:100%;background:#2E2214;border:1px solid #F2C98A;
color:#F2C98A;padding:12px;border-radius:999px;font-weight:700;cursor:pointer">Copy Connect Link</button>
<input id="lk" readonly value="{dl}" style="width:100%;margin-top:12px;padding:9px;border-radius:10px;
border:1px solid #3A1E2A;background:#070506;color:#A88E97;font-size:11px;box-sizing:border-box"/>
</div><script>
function cpL(){{var i=document.getElementById("lk"),b=document.getElementById("cp");i.select();
if(navigator.clipboard){{navigator.clipboard.writeText(i.value).then(function(){{b.innerText="Copied!";}}).catch(
function(){{document.execCommand("copy");b.innerText="Copied!";}});}}
else{{document.execCommand("copy");b.innerText="Copied!";}}}}
</script></body></html>"""

CARD_HTML = """<div style="background:#170B10;border:1px solid #F48FB1;border-radius:18px;padding:18px;
color:#FAF2F4;font-family:sans-serif;max-width:500px">
<h3 style="margin:0 0 12px">GhostEraser • {gpu} Live</h3>
<div style="display:flex;flex-wrap:wrap;gap:10px;margin-bottom:12px">
<a href="{dl}" target="_blank" rel="noopener noreferrer" style="display:inline-block;
background:#D93B68;color:#fff;padding:12px 20px;border-radius:999px;text-decoration:none;
font-weight:700">Connect GhostEraser App</a>
<a href="{il}" target="_blank" rel="noopener noreferrer" style="display:inline-block;
background:#241119;border:1px solid #F48FB1;color:#FAF2F4;padding:12px 16px;border-radius:999px;
text-decoration:none;font-weight:600">Open App (Intent)</a>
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
    il = (
        f"intent://connect?{q}#Intent;scheme=ghosteraser;"
        "action=android.intent.action.VIEW;category=android.intent.category.BROWSABLE;"
        "package=com.aistudio.ghosteraser.kxmzqv;end"
    )
    return HTMLResponse(BRIDGE_HTML.format(
        gpu=_html.escape(GPU_NAME, quote=True),
        dl=_html.escape(dl, quote=True),
        il=_html.escape(il, quote=True),
    ))

@app.get("/api/verify", dependencies=[Depends(verify)])
def verify_ep():
    _log("App verified connection to Colab server")
    return health()

@app.post("/api/extract", dependencies=[Depends(verify)])
def extract(req: ExtReq):
    su = valid_url(req.url)
    _log(f"Extracting video URL via yt-dlp: {su[:80]}")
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
    _log(f"[Detect {jid[:8]}] Received {tot / (1024 * 1024):.2f} MB upload -> queuing RapidOCR")
    JOBS[jid] = {"job_id": jid, "status": "processing", "progress": 0.06, "stage": "Queued on Colab RapidOCR..."}
    bt.add_task(detect_worker, jid, ip)
    return JOBS[jid]

def erase_worker(jid, ip, masks, op, model_name, fpx, dpx, ts_ms, te_ms):
    rp = jfile("raw", jid)
    t0 = time.time()
    try:
        coded_w, coded_h, rot_cw = probe_video_rotation(ip)
        cap = cv2.VideoCapture(str(ip))
        if hasattr(cv2, "CAP_PROP_ORIENTATION_AUTO"):
            cap.set(cv2.CAP_PROP_ORIENTATION_AUTO, 1)
        fps = cap.get(cv2.CAP_PROP_FPS) or 30.0
        if fps <= 1.0 or fps > 240.0:
            fps = 30.0
        tot = max(1, int(cap.get(cv2.CAP_PROP_FRAME_COUNT)))
        dur_ms = (tot / fps) * 1000.0
        ts = max(0.0, float(ts_ms))
        te = dur_ms if te_ms <= 0 else min(dur_ms, float(te_ms))
        if te <= ts + 200.0:
            ts, te = 0.0, dur_ms

        _log(f"[Erase {jid[:8]}] Starting {model_name.upper()} on {GPU_NAME} ({tot} frames @ {fps:.1f}fps, {len(masks)} masks, feather={fpx}, dilate={dpx})")

        wr = None
        manual_rot = None
        w, h = 0, 0
        i = 0
        inpainted_frames = 0
        last_tms = 0.0
        last_log_pct = -1

        while True:
            ok, fr = cap.read()
            if not ok or fr is None:
                break
            if manual_rot is None:
                manual_rot = determine_manual_rotation(fr.shape, coded_w, coded_h, rot_cw)
            if manual_rot:
                fr = apply_rotation(fr, manual_rot)
            if wr is None:
                h, w = fr.shape[:2]
                wr = cv2.VideoWriter(str(rp), cv2.VideoWriter_fourcc(*"mp4v"), fps, (w, h))

            pos_ms = float(cap.get(cv2.CAP_PROP_POS_MSEC))
            fallback_ms = (i / fps) * 1000.0
            tms = pos_ms if (pos_ms > 0.0 and pos_ms >= last_tms - 50.0) else fallback_ms
            last_tms = max(last_tms, tms)

            if ts - 1.0 <= tms <= te + 1.0:
                mk = None
                for m in masks:
                    if float(m.get("start_ms", 0)) <= tms <= float(m.get("end_ms", 0)):
                        if mk is None:
                            mk = np.zeros((h, w), dtype=np.uint8)
                        x1, y1 = max(0, int(float(m["x"]) * w)), max(0, int(float(m["y"]) * h))
                        x2 = min(w, int((float(m["x"]) + float(m["w"])) * w))
                        y2 = min(h, int((float(m["y"]) + float(m["h"])) * h))
                        if x2 > x1 and y2 > y1:
                            cv2.rectangle(mk, (x1, y1), (x2, y2), 255, -1)
                if mk is not None:
                    fr = inpaint_frame(fr, mk, model_name, fpx, dpx)
                    inpainted_frames += 1
                wr.write(fr)
            i += 1
            if i % 6 == 0 or i >= tot:
                prog = round(0.1 + 0.78 * min(1.0, i / tot), 2)
                JOBS[jid] = {
                    "job_id": jid, "status": "processing", "progress": prog,
                    "stage": f"Colab {model_name.upper()} · {i}/{tot}",
                }
                pct = int(prog * 100)
                if pct >= last_log_pct + 15:
                    last_log_pct = pct
                    elapsed_now = max(0.1, time.time() - t0)
                    vram_str = f" · VRAM {torch.cuda.memory_allocated() / 1e6:.0f}MB" if USE_CUDA else ""
                    _log(f"[Erase {jid[:8]}] Frame {i}/{tot} ({pct}%) · {inpainted_frames} GPU-inpainted · {i / elapsed_now:.1f} fps{vram_str}")
        cap.release()
        if wr is not None:
            wr.release()
        if USE_CUDA:
            torch.cuda.synchronize()
        JOBS[jid] = {"job_id": jid, "status": "processing", "progress": 0.91, "stage": "Encoding HD MP4..."}
        _log(f"[Erase {jid[:8]}] Encoding final H.264 + AAC MP4 ({w}x{h})...")
        ff = ["ffmpeg", "-y", "-i", str(rp)]
        if ts > 50.0 or te < dur_ms - 50.0:
            ff += ["-ss", f"{ts / 1000.0:.3f}", "-to", f"{te / 1000.0:.3f}"]
        ff += ["-i", str(ip), "-map", "0:v:0", "-map", "1:a?", "-c:v", "libx264", "-preset", "fast",
               "-crf", "20", "-pix_fmt", "yuv420p", "-metadata:s:v:0", "rotate=0",
               "-c:a", "aac", "-shortest", "-movflags", "+faststart", str(op)]
        subprocess.run(ff, check=True, capture_output=True)
        elapsed = time.time() - t0
        out_mb = op.stat().st_size / (1024 * 1024)
        _log(f"[Erase {jid[:8]}] DONE in {elapsed:.1f}s ({inpainted_frames} frames inpainted on {GPU_NAME}, output {out_mb:.2f} MB)")
        JOBS[jid] = {"job_id": jid, "status": "done", "progress": 1.0, "stage": "Cleaned",
                     "download_url": f"/api/jobs/{jid}/result"}
    except Exception as ex:
        _log(f"[Erase {jid[:8]}] ERROR: {ex}")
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
    _log(f"[Erase {jid[:8]}] Received {tot / (1024 * 1024):.2f} MB upload ({len(masks)} masks, model={sm.upper()})")
    JOBS[jid] = {"job_id": jid, "status": "processing", "progress": 0.05, "stage": f"Queued on Colab {sm.upper()}..."}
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
    _log(f"[Erase {jid[:8]}] Streaming cleaned MP4 back to Android app")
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

_log(f"4/4 FastAPI live on :{PORT} — opening Cloudflare HTTPS tunnel...")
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
    il = (
        f"intent://connect?{q}#Intent;scheme=ghosteraser;"
        "action=android.intent.action.VIEW;category=android.intent.category.BROWSABLE;"
        "package=com.aistudio.ghosteraser.kxmzqv;end"
    )
    bridge = f"{pub}/connect?key={urllib.parse.quote(SESSION_KEY, safe='')}"
    display(HTML(CARD_HTML.format(
        gpu=_html.escape(GPU_NAME, quote=True),
        dl=_html.escape(dl, quote=True),
        il=_html.escape(il, quote=True),
        pub=_html.escape(pub, quote=True),
        key=_html.escape(SESSION_KEY, quote=True),
    )))
    _log(f"READY! Tunnel={pub}")
    print(f"\nAPP LINK: {dl}\nBRIDGE LINK: {bridge}\nKEEP THIS TAB OPEN — LIVE GPU & OCR LOGS WILL APPEAR BELOW:", flush=True)
    while tp.poll() is None:
        time.sleep(15)
else:
    _log("Could not start Cloudflare tunnel. Please re-run this cell.")
