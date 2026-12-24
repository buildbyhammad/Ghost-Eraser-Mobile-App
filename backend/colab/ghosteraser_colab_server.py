import asyncio, difflib, hashlib, hmac, html as _html, ipaddress, json, os, queue, re, secrets
import shutil, socket, subprocess, sys, threading, time, traceback, urllib.parse, urllib.request, uuid
from collections import defaultdict, deque
from pathlib import Path
from IPython.display import display, HTML

def _log(msg: str):
    ts = time.strftime("%H:%M:%S")
    print(f"[{ts}] [GhostEraser-T4] {msg}", flush=True)

def _has_nvidia_gpu() -> bool:
    try:
        r = subprocess.run(["nvidia-smi", "-L"], capture_output=True, text=True, timeout=5)
        return r.returncode == 0 and "GPU" in r.stdout
    except Exception:
        return False

def _query_nvidia_smi() -> str:
    try:
        r = subprocess.run(
            ["nvidia-smi", "--query-gpu=utilization.gpu,memory.used,memory.total", "--format=csv,noheader,nounits"],
            capture_output=True, text=True, timeout=3,
        )
        if r.returncode == 0 and r.stdout.strip():
            parts = [p.strip() for p in r.stdout.strip().splitlines()[0].split(",")]
            if len(parts) == 3:
                return f"GPU {parts[0]}% | VRAM {parts[1]}/{parts[2]} MB"
    except Exception:
        pass
    return ""

HAS_NVIDIA = _has_nvidia_gpu()
_log(f"1/5 Checking T4 GPU & installing dependencies (NVIDIA GPU detected: {HAS_NVIDIA})...")
subprocess.run(["pkill", "-f", "cloudflared"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

# Ensure CUDA PyTorch is present when an NVIDIA GPU is attached
try:
    import torch as _t_chk
    _torch_cuda_ok = _t_chk.cuda.is_available()
except Exception:
    _torch_cuda_ok = False

if HAS_NVIDIA and not _torch_cuda_ok:
    _log("NVIDIA GPU found without CUDA PyTorch — installing CUDA 12.4 PyTorch runtime...")
    subprocess.check_call([
        sys.executable, "-m", "pip", "install", "-q", "--upgrade",
        "--index-url", "https://download.pytorch.org/whl/cu124", "torch", "torchvision",
    ])

# Install core API + video + latest yt-dlp (critical for YouTube Shorts/IG/TikTok) + GPU ONNX Runtime
_pkgs = ["fastapi", "uvicorn", "python-multipart", "opencv-python-headless", "rapidocr-onnxruntime"]
subprocess.check_call([sys.executable, "-m", "pip", "install", "-q"] + _pkgs)
subprocess.check_call([sys.executable, "-m", "pip", "install", "-q", "--upgrade", "yt-dlp"])

if HAS_NVIDIA:
    try:
        # Swap CPU onnxruntime for onnxruntime-gpu so RapidOCR runs on T4 CUDA cores too
        subprocess.run([sys.executable, "-m", "pip", "uninstall", "-y", "-q", "onnxruntime"],
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        subprocess.check_call([sys.executable, "-m", "pip", "install", "-q", "onnxruntime-gpu"])
    except Exception as _ort_err:
        _log(f"onnxruntime-gpu install skipped ({_ort_err}) — keeping CPU RapidOCR fallback")
        subprocess.run([sys.executable, "-m", "pip", "install", "-q", "onnxruntime"],
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

# Wire PyTorch's bundled CUDA/cuDNN shared libraries into LD_LIBRARY_PATH so onnxruntime-gpu finds libcudnn seamlessly
try:
    import site
    _lib_dirs = []
    for _sp in site.getsitepackages():
        _nv = Path(_sp) / "nvidia"
        if _nv.exists():
            for _sub in _nv.glob("*/lib"):
                if _sub.is_dir():
                    _lib_dirs.append(str(_sub))
    if _lib_dirs:
        os.environ["LD_LIBRARY_PATH"] = ":".join(_lib_dirs) + ":" + os.environ.get("LD_LIBRARY_PATH", "")
except Exception:
    pass

if not Path("/usr/local/bin/cloudflared").exists():
    urllib.request.urlretrieve(
        "https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-amd64",
        "/usr/local/bin/cloudflared",
    )
    os.chmod("/usr/local/bin/cloudflared", 0o755)

MODEL_FILE = Path("/content/ghosteraser_models/big-lama.pt")
MODEL_FILE.parent.mkdir(parents=True, exist_ok=True)
if not MODEL_FILE.exists() or MODEL_FILE.stat().st_size < 10_000_000:
    _log("2/5 Downloading Big-LaMa neural model...")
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
GPU_NAME = torch.cuda.get_device_name(0) if USE_CUDA else "Colab CPU (Switch Runtime to T4 GPU!)"

# Tune PyTorch CUDA allocator & cuDNN kernels for max T4 throughput
GPU_VRAM_TOTAL_MB = 0
GPU_BATCH_SIZE = 1
USE_FP16_LAMA = False
if USE_CUDA:
    torch.backends.cudnn.benchmark = True
    torch.backends.cuda.matmul.allow_tf32 = True
    torch.backends.cudnn.allow_tf32 = True
    try:
        torch.set_float32_matmul_precision("high")
    except Exception:
        pass
    _free_b, _tot_b = torch.cuda.mem_get_info()
    GPU_VRAM_TOTAL_MB = int(_tot_b / (1024 * 1024))
    _free_gb = _free_b / (1024 ** 3)
    # T4 has ~15-16 GB VRAM -> batch 16 saturates CUDA/Tensor cores while keeping safe headroom for NVENC & OCR
    if _free_gb >= 11.0:
        GPU_BATCH_SIZE = 16
    elif _free_gb >= 6.5:
        GPU_BATCH_SIZE = 8
    elif _free_gb >= 3.5:
        GPU_BATCH_SIZE = 4
    else:
        GPU_BATCH_SIZE = 2
else:
    _log("WARNING: No CUDA GPU active! In Colab click Runtime -> Change runtime type -> T4 GPU.")

_log(f"3/5 Loading Big-LaMa on {GPU_NAME} ({GPU_VRAM_TOTAL_MB} MB VRAM, batch_size={GPU_BATCH_SIZE})...")
LAMA_MODEL = torch.jit.load(str(MODEL_FILE), map_location=DEVICE).eval()

if USE_CUDA:
    # Self-test FP16 Tensor Core autocast vs FP32 on TorchScript Big-LaMa (cuFFT safe probe!)
    with torch.inference_mode():
        _test_img = torch.rand((2, 3, 512, 512), dtype=torch.float32, device=DEVICE)
        _test_msk = torch.zeros((2, 1, 512, 512), dtype=torch.float32, device=DEVICE)
        _test_msk[:, :, 200:260, 140:360] = 1.0
        try:
            with torch.amp.autocast("cuda", dtype=torch.float16):
                _p16 = LAMA_MODEL(_test_img, _test_msk)
            if torch.isfinite(_p16).all() and float(_p16.abs().max()) > 0.01:
                USE_FP16_LAMA = True
                _log("Big-LaMa FP16 Tensor Core autocast verified (2x T4 speedup enabled!)")
        except Exception as _fp16_err:
            USE_FP16_LAMA = False
            _log(f"Big-LaMa running in full FP32 CUDA batched mode ({str(_fp16_err)[:60]})")
        # Warm up full target batch size so cuDNN autotuner picks fastest T4 kernels upfront
        try:
            _wb = min(GPU_BATCH_SIZE, 8)
            _w_img = torch.zeros((_wb, 3, 512, 512), dtype=torch.float32, device=DEVICE)
            _w_msk = torch.zeros((_wb, 1, 512, 512), dtype=torch.float32, device=DEVICE)
            with torch.amp.autocast("cuda", dtype=torch.float16, enabled=USE_FP16_LAMA):
                _ = LAMA_MODEL(_w_img, _w_msk)
            torch.cuda.synchronize()
            del _w_img, _w_msk, _test_img, _test_msk
        except Exception:
            torch.cuda.empty_cache()
    _log(f"Big-LaMa GPU ready! {_query_nvidia_smi()}")

# Initialize RapidOCR with GPU CUDAExecutionProvider if available, with safe CPU fallback
OCR_ON_GPU = False
def _init_rapidocr():
    global OCR_ON_GPU
    if USE_CUDA:
        try:
            import onnxruntime as _ort
            if hasattr(_ort, "preload_dlls"):
                try:
                    _ort.preload_dlls()
                except Exception:
                    pass
            _provs = _ort.get_available_providers()
            if "CUDAExecutionProvider" in _provs:
                _eng = RapidOCR(det_use_cuda=True, cls_use_cuda=True, rec_use_cuda=True)
                _eng(np.zeros((128, 128, 3), dtype=np.uint8))
                OCR_ON_GPU = True
                _log("RapidOCR PP-OCRv4 initialized on T4 CUDAExecutionProvider!")
                return _eng
        except Exception as _ocr_gpu_err:
            _log(f"RapidOCR GPU provider unavailable ({str(_ocr_gpu_err)[:65]}) -> using fast CPU ONNX")
    _eng = RapidOCR()
    _log("RapidOCR PP-OCRv4 initialized on CPU ONNX")
    return _eng

OCR_ENGINE = _init_rapidocr()

# Probe NVIDIA NVENC hardware H.264 encoder on T4 GPU
def _probe_nvenc() -> bool:
    if not USE_CUDA:
        return False
    try:
        r = subprocess.run(
            ["ffmpeg", "-y", "-hide_banner", "-loglevel", "error",
             "-f", "lavfi", "-i", "color=c=black:s=256x256:d=0.1",
             "-c:v", "h264_nvenc", "-preset", "p4", "-f", "null", "-"],
            capture_output=True, text=True, timeout=10,
        )
        return r.returncode == 0
    except Exception:
        return False

USE_NVENC = _probe_nvenc()
_log(f"Hardware Video Encoder: {'NVIDIA h264_nvenc (T4 GPU!)' if USE_NVENC else 'libx264 fast CPU'}")

# Persistent cache & checkpoint directory (survives cell/tunnel restarts inside Colab!)
CACHE_ROOT = Path("/content/ghosteraser_cache").resolve()
MEDIA_DIR = CACHE_ROOT / "media"
DETECT_DIR = CACHE_ROOT / "detect"
ERASE_DIR = CACHE_ROOT / "erase"
DOWNLOADS_DIR = CACHE_ROOT / "downloads"
for _d in (MEDIA_DIR, DETECT_DIR, ERASE_DIR, DOWNLOADS_DIR):
    _d.mkdir(parents=True, exist_ok=True)

SESSION_KEY = os.environ.get("GHOSTERASER_API_KEY", "").strip() or secrets.token_urlsafe(18)
JOB_RE = re.compile(r"^[0-9a-f]{16,64}$")
SHA_RE = re.compile(r"^[0-9a-f]{16,64}$")
JOBS = {}
ACTIVE_JOB_LOCKS = {}
ACTIVE_LOCK_GUARD = threading.Lock()
RATES = defaultdict(deque)
TUNNEL_BOX = {"url": ""}

app = FastAPI(title="GhostEraser Colab T4 Pro")
app.add_middleware(CORSMiddleware, allow_origins=["*"], allow_methods=["*"], allow_headers=["*"])

def _atomic_write_json(path: Path, data: dict):
    tmp = path.with_suffix(path.suffix + ".tmp")
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(data, f, separators=(",", ":"))
    os.replace(tmp, path)

def _read_json(path: Path):
    try:
        if path.exists():
            with open(path, "r", encoding="utf-8") as f:
                return json.load(f)
    except Exception:
        pass
    return None

def _acquire_job_lock(key: str) -> threading.Lock:
    with ACTIVE_LOCK_GUARD:
        lk = ACTIVE_JOB_LOCKS.get(key)
        if lk is None:
            lk = threading.Lock()
            ACTIVE_JOB_LOCKS[key] = lk
        return lk

def _prune_cache_if_needed(max_bytes: int = 2_400_000_000):
    """Evict oldest completed erase outputs/media if cache exceeds ~2.4 GB so Colab disk never fills."""
    try:
        entries = []
        total = 0
        for p in CACHE_ROOT.rglob("*"):
            if p.is_file():
                sz = p.stat().st_size
                total += sz
                entries.append((p.stat().st_mtime, sz, p))
        if total <= max_bytes:
            return
        entries.sort(key=lambda x: x[0])
        for _, sz, p in entries:
            if total <= int(max_bytes * 0.72):
                break
            if p.name in ("state.json", "ckpt.json"):
                continue
            try:
                p.unlink(missing_ok=True)
                total -= sz
            except Exception:
                pass
    except Exception:
        pass

def _rehydrate_cached_jobs():
    """Reload completed & resumable checkpoints on boot so re-running the cell never loses progress."""
    restored = 0
    for st_file in ERASE_DIR.glob("*/state.json"):
        st = _read_json(st_file)
        if not st or not st.get("job_id"):
            continue
        jid = st["job_id"]
        out_mp4 = st_file.parent / "out.mp4"
        if st.get("status") == "done" and out_mp4.exists() and out_mp4.stat().st_size > 1024:
            JOBS[jid] = {
                "job_id": jid, "status": "done", "progress": 1.0,
                "stage": "Cleaned (Cached on Colab T4)",
                "download_url": f"/api/jobs/{jid}/result",
            }
            restored += 1
    for ck_file in DETECT_DIR.glob("*/ckpt.json"):
        ck = _read_json(ck_file)
        if not ck or not ck.get("job_id"):
            continue
        jid = ck["job_id"]
        if ck.get("status") == "done" and isinstance(ck.get("masks"), list):
            JOBS[jid] = {
                "job_id": jid, "status": "done", "progress": 1.0,
                "stage": f"Found {len(ck['masks'])} timed text tracks (Cached)",
                "masks": ck["masks"],
            }
            restored += 1
    if restored:
        _log(f"Rehydrated {restored} cached/resumable job(s) from {CACHE_ROOT}")

_rehydrate_cached_jobs()

def verify(request: Request, x_api_key: str = Header(default="")):
    ip = request.client.host if request.client else "unknown"
    now = time.time()
    b = RATES[ip]
    while b and now - b[0] > 60:
        b.popleft()
    if len(b) >= 360:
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

def _safe_hex_id(val: str, label: str = "id") -> str:
    v = val.strip().lower()
    if not JOB_RE.fullmatch(v):
        raise HTTPException(400, f"Invalid {label}")
    return v

def _media_path_for_sha(sha: str) -> Path:
    s = _safe_hex_id(sha, "video_sha256")
    return (MEDIA_DIR / f"{s}.mp4").resolve()

def _compute_erase_job_key(video_sha: str, masks: list, model_name: str, fpx: int, dpx: int, ts_ms: int, te_ms: int) -> str:
    canonical_masks = [
        {
            "x": round(float(m["x"]), 4), "y": round(float(m["y"]), 4),
            "w": round(float(m["w"]), 4), "h": round(float(m["h"]), 4),
            "s": int(m.get("start_ms", 0)), "e": int(m.get("end_ms", 0)),
        }
        for m in masks
    ]
    payload = json.dumps({
        "v": video_sha, "m": canonical_masks, "model": model_name,
        "f": int(fpx), "d": int(dpx), "ts": int(ts_ms), "te": int(te_ms), "ver": 3,
    }, sort_keys=True, separators=(",", ":"))
    return hashlib.sha256(payload.encode("utf-8")).hexdigest()[:32]

def _compute_detect_job_key(video_sha: str) -> str:
    return hashlib.sha256(f"det_v3:{video_sha}".encode("utf-8")).hexdigest()[:32]

async def _save_upload_dedup(video: UploadFile):
    """Stream upload to disk while computing SHA-256 so identical videos are cached & deduplicated."""
    tmp_path = MEDIA_DIR / f"upload_{uuid.uuid4().hex}.tmp"
    hasher = hashlib.sha256()
    tot = 0
    try:
        with open(tmp_path, "wb") as f:
            while True:
                c = await video.read(1048576)
                if not c:
                    break
                tot += len(c)
                if tot > 250 * 1024 * 1024:
                    raise HTTPException(413, "250MB limit")
                hasher.update(c)
                f.write(c)
        sha = hasher.hexdigest()[:32]
        final_path = _media_path_for_sha(sha)
        if not final_path.exists() or final_path.stat().st_size != tot:
            os.replace(tmp_path, final_path)
        else:
            tmp_path.unlink(missing_ok=True)
        return sha, final_path, tot
    except Exception:
        tmp_path.unlink(missing_ok=True)
        raise

# =============================================================================
# Video Orientation & Metadata Normalization
# =============================================================================

def probe_video_rotation(path: Path):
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
                    rot = (-int(float(sd["rotation"]))) % 360
                    break
        return cw, ch, rot
    except Exception:
        return 0, 0, 0

def determine_manual_rotation(frame_shape, coded_w: int, coded_h: int, rot_cw: int) -> int:
    if rot_cw not in (90, 180, 270):
        return 0
    fh, fw = frame_shape[:2]
    if rot_cw in (90, 270) and coded_w > 0 and coded_h > 0:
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

# =============================================================================
# Native-Resolution Square/Tiled Batched Big-LaMa GPU Engine (ClipawClip Quality!)
# =============================================================================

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

def _extract_reflected_square(img: np.ndarray, mask_core: np.ndarray, cx: int, cy: int, side: int):
    """Extract a 1:1 square native-resolution context patch with reflection padding at video borders."""
    h, w = img.shape[:2]
    half = side // 2
    x1, y1 = cx - half, cy - half
    x2, y2 = x1 + side, y1 + side

    pl = max(0, -x1)
    pt = max(0, -y1)
    pr = max(0, x2 - w)
    pb = max(0, y2 - h)

    sx1, sy1 = max(0, x1), max(0, y1)
    sx2, sy2 = min(w, x2), min(h, y2)

    sub_img = img[sy1:sy2, sx1:sx2]
    sub_msk = mask_core[sy1:sy2, sx1:sx2]

    if pl or pt or pr or pb:
        sub_img = cv2.copyMakeBorder(sub_img, pt, pb, pl, pr, cv2.BORDER_REFLECT_101)
        sub_msk = cv2.copyMakeBorder(sub_msk, pt, pb, pl, pr, cv2.BORDER_CONSTANT, value=0)

    return sub_img, sub_msk, (sx1, sy1, sx2, sy2, pl, pt, pl + (sx2 - sx1), pt + (sy2 - sy1))

def _plan_square_tiles_for_component(bx: int, by: int, bw: int, bh: int, pad: int):
    """
    Plan 1:1 aspect-ratio-preserving square tiles for a mask component.
    - Standard watermarks/captions -> single centered square crop (zero distortion!).
    - Ultra-wide 1080p subtitles (bw > 384) -> overlapping horizontal 512x512 native tiles (zero blur!).
    """
    tiles = []
    if bw <= 384 and bh <= 384:
        side = min(512, max(256, max(bw, bh) + 2 * pad))
        side = ((side + 7) // 8) * 8
        tiles.append((bx + bw // 2, by + bh // 2, side))
        return tiles

    # Tile along whichever axis exceeds 384px while preserving 1:1 square geometry
    tile_side = 512
    stride = 320  # 192px smooth overlap between adjacent native tiles
    if bw >= bh:
        cy = by + bh // 2
        start_cx = bx + min(bw // 2, tile_side // 2 - pad // 2)
        end_cx = bx + bw - min(bw // 2, tile_side // 2 - pad // 2)
        if end_cx <= start_cx:
            tiles.append((bx + bw // 2, cy, tile_side))
        else:
            cx = start_cx
            while cx < end_cx:
                tiles.append((int(cx), int(cy), tile_side))
                cx += stride
            tiles.append((int(end_cx), int(cy), tile_side))
    else:
        cx = bx + bw // 2
        start_cy = by + min(bh // 2, tile_side // 2 - pad // 2)
        end_cy = by + bh - min(bh // 2, tile_side // 2 - pad // 2)
        if end_cy <= start_cy:
            tiles.append((cx, by + bh // 2, tile_side))
        else:
            cy = start_cy
            while cy < end_cy:
                tiles.append((int(cx), int(cy), tile_side))
                cy += stride
            tiles.append((int(cx), int(end_cy), tile_side))
    return tiles

def _match_patch_color(pred_bgr: np.ndarray, orig_bgr: np.ndarray, mask_core: np.ndarray, fpx: int) -> np.ndarray:
    """Subtle Lab luminance/chroma alignment using the clean surrounding border ring to eliminate tonal halos."""
    try:
        rk = max(7, int(fpx) * 2 + 5) | 1
        dil = cv2.dilate(mask_core, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (rk, rk)), iterations=1)
        ring = (dil > 127) & (mask_core <= 127)
        if int(ring.sum()) < 40:
            return pred_bgr
        orig_ring = orig_bgr[ring].astype(np.float32)
        pred_ring = pred_bgr[ring].astype(np.float32)
        shift = np.clip(orig_ring.mean(axis=0) - pred_ring.mean(axis=0), -10.0, 10.0)
        return np.clip(pred_bgr.astype(np.float32) + shift[None, None, :], 0, 255).astype(np.uint8)
    except Exception:
        return pred_bgr

def _run_lama_gpu_batch(imgs_rgb_512: list, masks_512: list) -> list:
    """
    Execute batched Big-LaMa forward pass across T4 CUDA/Tensor cores with automatic OOM self-healing.
    Utilizes pinned memory + non_blocking async H2D copy + FP16 autocast (when verified).
    """
    global GPU_BATCH_SIZE
    n = len(imgs_rgb_512)
    if n == 0:
        return []
    results = [None] * n
    idx = 0
    while idx < n:
        cur_bs = max(1, min(GPU_BATCH_SIZE, n - idx))
        try:
            b_imgs = np.stack(imgs_rgb_512[idx:idx + cur_bs], axis=0)  # (B, 512, 512, 3) uint8
            b_msks = np.stack(masks_512[idx:idx + cur_bs], axis=0)     # (B, 512, 512) uint8

            it = torch.from_numpy(b_imgs).permute(0, 3, 1, 2).contiguous()
            mt = torch.from_numpy((b_msks > 127).astype(np.float32)).unsqueeze(1).contiguous()
            if USE_CUDA:
                it = it.pin_memory().to(DEVICE, non_blocking=True).float().div_(255.0)
                mt = mt.pin_memory().to(DEVICE, non_blocking=True)
            else:
                it = it.float().div_(255.0)

            with torch.inference_mode():
                if USE_CUDA and USE_FP16_LAMA:
                    with torch.amp.autocast("cuda", dtype=torch.float16):
                        pr = LAMA_MODEL(it, mt)
                else:
                    pr = LAMA_MODEL(it, mt)
                pr = pr.float().clamp_(0.0, 255.0)
                if float(pr.max()) <= 1.5:
                    pr.mul_(255.0)
                pr_np = pr.to(torch.uint8).permute(0, 2, 3, 1).cpu().numpy()

            for k in range(cur_bs):
                results[idx + k] = pr_np[k]
            idx += cur_bs
        except RuntimeError as ex:
            if "out of memory" in str(ex).lower() and USE_CUDA and GPU_BATCH_SIZE > 1:
                torch.cuda.empty_cache()
                GPU_BATCH_SIZE = max(1, GPU_BATCH_SIZE // 2)
                _log(f"CUDA OOM self-heal: reduced GPU_BATCH_SIZE -> {GPU_BATCH_SIZE}, retrying batch cleanly...")
            else:
                raise
    return results

def inpaint_frames_batch(frames_bgr: list, masks_u8: list, model_name: str, fpx: int, dpx: int, temporal_cache: dict) -> list:
    """
    Process a whole batch of video frames simultaneously on the T4 GPU!
    - Preserves native 1:1 aspect ratio via reflected square crops + overlapping wide-caption tiles.
    - Uses minimal core mask for LaMa + outer-ring distance feathering + subtle color matching.
    - Applies smart temporal ring-diff caching/blending to eliminate flicker & accelerate static regions.
    """
    n_frames = len(frames_bgr)
    outputs = [fr.copy() for fr in frames_bgr]
    if n_frames == 0:
        return outputs

    # Fast OpenCV path for Telea / Navier-Stokes
    if model_name in ("telea", "ns"):
        flag = cv2.INPAINT_TELEA if model_name == "telea" else cv2.INPAINT_NS
        for i in range(n_frames):
            mk = masks_u8[i]
            if mk is None:
                continue
            core = cv2.dilate(mk, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (max(1, dpx) * 2 + 1, max(1, dpx) * 2 + 1))) if dpx > 0 else mk
            if not np.any(core > 127):
                continue
            fk = max(1, fpx) * 2 + 1
            outer = cv2.dilate(core, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (fk, fk))) if fpx > 0 else core
            pred = cv2.inpaint(frames_bgr[i], outer, max(3, dpx + fpx // 2 + 3), flag)
            s = build_feather(core, fpx)
            outputs[i] = (pred.astype(np.float32) * s + frames_bgr[i].astype(np.float32) * (1.0 - s)).astype(np.uint8)
        return outputs

    # Big-LaMa Batched Native-Resolution GPU Path
    dk = max(1, int(dpx)) * 2 + 1
    d_kernel = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (dk, dk)) if dpx > 0 else None
    # Scale Big-LaMa inpaint rim with feather_px so Edge Feather genuinely blends inpainted pixels across the full feather width!
    feather_rim = max(2, int(round(fpx * 0.65))) if fpx > 0 else 0
    rim_kernel = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (feather_rim * 2 + 1, feather_rim * 2 + 1)) if feather_rim > 0 else None
    pad = max(72, int(dpx) + int(fpx) + 48)

    patch_imgs_512 = []
    patch_msks_512 = []
    patch_meta = []  # (frame_idx, comp_key, side, coords, core_crop, sub_img_orig, ring_sig, can_blend)
    frame_cores = [None] * n_frames

    for f_i in range(n_frames):
        mk = masks_u8[f_i]
        if mk is None:
            continue
        core = cv2.dilate(mk, d_kernel, iterations=1) if d_kernel is not None else mk
        if not np.any(core > 127):
            continue
        frame_cores[f_i] = core
        # Slight grouping dilation so adjacent word boxes within 36px merge cleanly into one context crop
        grp = cv2.dilate(core, cv2.getStructuringElement(cv2.MORPH_RECT, (37, 25)), iterations=1)
        num_labels, labels, stats, _ = cv2.connectedComponentsWithStats((grp > 127).astype(np.uint8), connectivity=8)

        for lbl in range(1, num_labels):
            bx = int(stats[lbl, cv2.CC_STAT_LEFT])
            by = int(stats[lbl, cv2.CC_STAT_TOP])
            bw = int(stats[lbl, cv2.CC_STAT_WIDTH])
            bh = int(stats[lbl, cv2.CC_STAT_HEIGHT])
            if bw <= 1 or bh <= 1:
                continue
            tiles = _plan_square_tiles_for_component(bx, by, bw, bh, pad)
            for t_idx, (tcx, tcy, side) in enumerate(tiles):
                sub_img, sub_core, coords = _extract_reflected_square(frames_bgr[f_i], core, tcx, tcy, side)
                if not np.any(sub_core > 127):
                    continue
                # Compute lightweight context-ring signature for temporal stability & static-shot cache
                comp_key = (tcx // 24, tcy // 24, side // 32, t_idx)
                small_ctx = cv2.resize(sub_img, (48, 48), interpolation=cv2.INTER_AREA)
                small_msk = cv2.resize(sub_core, (48, 48), interpolation=cv2.INTER_NEAREST)
                ctx_pixels = small_ctx[small_msk <= 127]
                prev_entry = temporal_cache.get(comp_key)
                ring_mad = 999.0
                if prev_entry is not None and prev_entry["ctx"].shape == ctx_pixels.shape and ctx_pixels.size > 30:
                    ring_mad = float(np.mean(np.abs(ctx_pixels.astype(np.float32) - prev_entry["ctx"].astype(np.float32))))
                # Static background under watermark/subtitle -> reuse cached clean patch directly!
                if prev_entry is not None and ring_mad < 2.0 and prev_entry["patch"].shape == sub_img.shape:
                    sx1, sy1, sx2, sy2, pl, pt, pr_x, pb_y = coords
                    valid_pred = prev_entry["patch"][pt:pb_y, pl:pr_x]
                    valid_core = sub_core[pt:pb_y, pl:pr_x]
                    valid_orig = outputs[f_i][sy1:sy2, sx1:sx2]
                    s = build_feather(valid_core, fpx)
                    outputs[f_i][sy1:sy2, sx1:sx2] = (
                        valid_pred.astype(np.float32) * s + valid_orig.astype(np.float32) * (1.0 - s)
                    ).astype(np.uint8)
                    continue

                # Feed core + feather shoulder into Big-LaMa so both Mask Expand and Edge Feather produce true smooth transitions!
                lama_msk = cv2.dilate(sub_core, rim_kernel, iterations=1) if rim_kernel is not None else sub_core
                if side != 512:
                    i5 = cv2.resize(cv2.cvtColor(sub_img, cv2.COLOR_BGR2RGB), (512, 512), interpolation=cv2.INTER_AREA)
                    m5 = cv2.resize(lama_msk, (512, 512), interpolation=cv2.INTER_NEAREST)
                else:
                    i5 = cv2.cvtColor(sub_img, cv2.COLOR_BGR2RGB)
                    m5 = lama_msk
                patch_imgs_512.append(i5)
                patch_msks_512.append(m5)
                patch_meta.append((f_i, comp_key, side, coords, sub_core, sub_img, ctx_pixels, ring_mad < 8.0))

    # Execute ONE batched GPU forward pass for all tiles across the entire frame batch!
    if patch_imgs_512:
        preds_rgb_512 = _run_lama_gpu_batch(patch_imgs_512, patch_msks_512)
        for pred_rgb, meta in zip(preds_rgb_512, patch_meta):
            f_i, comp_key, side, coords, sub_core, sub_img, ctx_pixels, temporal_blend = meta
            pred_bgr = cv2.cvtColor(pred_rgb, cv2.COLOR_RGB2BGR)
            if side != 512:
                pred_bgr = cv2.resize(pred_bgr, (side, side), interpolation=cv2.INTER_CUBIC)
            pred_bgr = _match_patch_color(pred_bgr, sub_img, sub_core, fpx)

            # Subtle temporal stabilization on low-motion regions eliminates micro-shimmer
            prev_entry = temporal_cache.get(comp_key)
            if temporal_blend and prev_entry is not None and prev_entry["patch"].shape == pred_bgr.shape:
                pred_bgr = cv2.addWeighted(pred_bgr, 0.82, prev_entry["patch"], 0.18, 0.0)

            temporal_cache[comp_key] = {"ctx": ctx_pixels, "patch": pred_bgr}

            sx1, sy1, sx2, sy2, pl, pt, pr_x, pb_y = coords
            valid_pred = pred_bgr[pt:pb_y, pl:pr_x]
            valid_core = sub_core[pt:pb_y, pl:pr_x]
            valid_orig = outputs[f_i][sy1:sy2, sx1:sx2]
            s = build_feather(valid_core, fpx)
            outputs[f_i][sy1:sy2, sx1:sx2] = (
                valid_pred.astype(np.float32) * s + valid_orig.astype(np.float32) * (1.0 - s)
            ).astype(np.uint8)

    return outputs

# =============================================================================
# Accurate, GPU-Accelerated, Checkpointed RapidOCR Detection Engine
# =============================================================================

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

WATERMARK_HINT_RE = re.compile(r"(@[a-z0-9_.-]{2,}|tiktok|capcut|reels|shorts|instagram|watermark)", re.I)

def merge_same_line_boxes(dets):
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

def detect_worker(jid: str, video_sha: str, ip: Path, force_restart: bool = False):
    lock = _acquire_job_lock(f"det_{jid}")
    if not lock.acquire(blocking=False):
        return
    t0 = time.time()
    job_dir = DETECT_DIR / jid
    job_dir.mkdir(parents=True, exist_ok=True)
    ckpt_file = job_dir / "ckpt.json"

    try:
        # Check completed cache first (instant 0.1s return!)
        if not force_restart:
            ck = _read_json(ckpt_file)
            if ck and ck.get("status") == "done" and isinstance(ck.get("masks"), list):
                _log(f"[Detect {jid[:8]}] Cache hit! Returning {len(ck['masks'])} tracks immediately.")
                JOBS[jid] = {
                    "job_id": jid, "status": "done", "progress": 1.0,
                    "stage": f"Found {len(ck['masks'])} timed text tracks (Cached)",
                    "masks": ck["masks"],
                }
                return

        coded_w, coded_h, rot_cw = probe_video_rotation(ip)
        cap = cv2.VideoCapture(str(ip))
        if hasattr(cv2, "CAP_PROP_ORIENTATION_AUTO"):
            cap.set(cv2.CAP_PROP_ORIENTATION_AUTO, 1)
        fps = cap.get(cv2.CAP_PROP_FPS) or 30.0
        if fps <= 1.0 or fps > 240.0:
            fps = 30.0
        est_tot = max(1, int(cap.get(cv2.CAP_PROP_FRAME_COUNT)))
        est_dur_ms = int((est_tot / fps) * 1000.0)
        step = max(1, int(round(fps * 0.18)))
        if est_tot / step > 140:
            step = max(1, int(round(est_tot / 140.0)))
        step_ms = (step / fps) * 1000.0
        max_gap_ms = int(step_ms * 2.3) + 220

        # Resume from mid-scan checkpoint if available
        tracks = []
        resume_after_frame = -1
        sampled_count = 0
        last_tms = 0.0
        if not force_restart:
            ck = _read_json(ckpt_file)
            if ck and ck.get("status") == "processing" and ck.get("step") == step and isinstance(ck.get("tracks"), list):
                tracks = ck["tracks"]
                resume_after_frame = int(ck.get("last_frame_idx", -1))
                sampled_count = int(ck.get("sampled_count", 0))
                last_tms = float(ck.get("last_tms", 0.0))
                _log(f"[Detect {jid[:8]}] Resuming RapidOCR from frame {resume_after_frame + 1} (sample {sampled_count})!")

        expected_samples = max(1, (est_tot + step - 1) // step)
        manual_rot = None
        frame_idx = 0
        w, h = 1, 1
        last_log_pct = -1
        ocr_mode = "GPU" if OCR_ON_GPU else "CPU"
        _log(f"[Detect {jid[:8]}] RapidOCR ({ocr_mode}) scan started ({est_tot} frames @ {fps:.1f}fps, stride={step}, rot={rot_cw})")

        while True:
            ok = cap.grab()
            if not ok:
                break
            if frame_idx <= resume_after_frame:
                frame_idx += 1
                continue
            if frame_idx % step == 0:
                ok_ret, fr = cap.retrieve()
                if not ok_ret or fr is None:
                    frame_idx += 1
                    continue
                if manual_rot is None:
                    manual_rot = determine_manual_rotation(fr.shape, coded_w, coded_h, rot_cw)
                if manual_rot:
                    fr = apply_rotation(fr, manual_rot)
                h, w = fr.shape[:2]

                pos_ms = float(cap.get(cv2.CAP_PROP_POS_MSEC))
                fallback_ms = (frame_idx / fps) * 1000.0
                tms = pos_ms if (pos_ms > 0.0 and pos_ms >= last_tms - 50.0) else fallback_ms
                last_tms = max(last_tms, tms)

                try:
                    ocr_out, _ = OCR_ENGINE(fr)
                except Exception as ocr_ex:
                    _log(f"[Detect {jid[:8]}] Frame {frame_idx} OCR skip ({ocr_ex})")
                    ocr_out = None

                frame_dets = []
                for item in (ocr_out or []):
                    bbox, raw_text, conf = item[0], str(item[1]).strip(), float(item[2])
                    clean_text = re.sub(r"\s+", " ", raw_text).strip()
                    ntext = norm_ocr_text(clean_text)
                    if conf < 0.52 or len(ntext) == 0:
                        continue
                    xs, ys = [float(pt[0]) for pt in bbox], [float(pt[1]) for pt in bbox]
                    # Expand slightly on the left for social watermark icons (e.g. TikTok/CapCut logo beside @user)
                    is_wm = bool(WATERMARK_HINT_RE.search(clean_text))
                    pad_l = 0.022 if is_wm else 0.008
                    l = max(0.0, (min(xs) / w) - pad_l)
                    t = max(0.0, (min(ys) / h) - 0.007)
                    r = min(1.0, (max(xs) / w) + 0.009)
                    b = min(1.0, (max(ys) / h) + 0.007)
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
                        if idx_tr in used_track_ids or tms - tr["last_ms"] > max_gap_ms:
                            continue
                        tb = tr["last_box"]
                        tcy = (tb[1] + tb[3]) * 0.5
                        ov = iou((l, t, r, b), tb)
                        h_inter = max(0.0, min(r, tb[2]) - max(l, tb[0]))
                        h_union = max(1e-5, max(r, tb[2]) - min(l, tb[0]))
                        h_ov = h_inter / h_union
                        if not ((ov >= 0.22) or (abs(dcy - tcy) < 0.036 and h_ov >= 0.32)):
                            continue
                        sim = text_similarity(det["norm"], tr["norm"])
                        if sim < 0.48:
                            continue
                        score = sim * 0.65 + max(ov, h_ov * 0.5) * 0.35
                        if score > best_score:
                            best_score = score
                            best_tr = (idx_tr, tr)

                    if best_tr is not None:
                        idx_tr, tr = best_tr
                        used_track_ids.add(idx_tr)
                        tr["boxes"].append([l, t, r, b])
                        tr["last_box"] = [l, t, r, b]
                        tr["last_ms"] = tms
                        tr["max_conf"] = max(tr["max_conf"], det["conf"])
                        if len(det["text"]) > len(tr["label"]) and det["conf"] >= tr["max_conf"] - 0.12:
                            tr["label"] = det["text"][:28]
                            tr["norm"] = det["norm"]
                    else:
                        tracks.append({
                            "label": det["text"][:28], "norm": det["norm"],
                            "boxes": [[l, t, r, b]], "last_box": [l, t, r, b],
                            "first_ms": tms, "last_ms": tms, "max_conf": det["conf"],
                        })

                sampled_count += 1
                prog = round(0.08 + 0.88 * min(1.0, sampled_count / expected_samples), 2)
                JOBS[jid] = {
                    "job_id": jid, "status": "processing", "progress": prog,
                    "stage": f"Colab RapidOCR ({ocr_mode}) · {sampled_count}/{expected_samples}",
                }
                # Commit OCR checkpoint every 15 samples
                if sampled_count % 15 == 0:
                    _atomic_write_json(ckpt_file, {
                        "job_id": jid, "video_sha": video_sha, "status": "processing",
                        "step": step, "last_frame_idx": frame_idx, "sampled_count": sampled_count,
                        "last_tms": last_tms, "tracks": tracks,
                    })
                pct = int(prog * 100)
                if pct >= last_log_pct + 20:
                    last_log_pct = pct
                    _log(f"[Detect {jid[:8]}] {sampled_count}/{expected_samples} ({pct}%) · {len(tracks)} tracks · {_query_nvidia_smi()}")
            frame_idx += 1

        cap.release()
        actual_dur_ms = max(est_dur_ms, int((frame_idx / fps) * 1000.0), int(last_tms))
        half_step = int(step_ms * 0.55)

        final_tracks = []
        for tr in tracks:
            if len(tr["boxes"]) < 2 and not (tr["max_conf"] >= 0.82 and len(tr["norm"]) >= 3):
                continue
            arr = np.array(tr["boxes"], dtype=np.float32)
            bl = float(np.percentile(arr[:, 0], 10))
            bt = float(np.percentile(arr[:, 1], 10))
            br = float(np.percentile(arr[:, 2], 90))
            bb = float(np.percentile(arr[:, 3], 90))
            s_ms = max(0, int(tr["first_ms"]) - half_step)
            e_ms = min(actual_dur_ms, int(tr["last_ms"]) + half_step)
            if e_ms - s_ms < 250:
                e_ms = min(actual_dur_ms, s_ms + 300)
            final_tracks.append({
                "label": tr["label"], "x": round(bl, 4), "y": round(bt, 4),
                "w": round(max(0.035, br - bl), 4), "h": round(max(0.022, bb - bt), 4),
                "start_ms": int(s_ms), "end_ms": int(max(s_ms + 250, e_ms)),
            })

        final_tracks.sort(key=lambda m: (m["start_ms"], m["y"]))
        masks = final_tracks[:40]
        _atomic_write_json(ckpt_file, {
            "job_id": jid, "video_sha": video_sha, "status": "done", "masks": masks,
        })
        _log(f"[Detect {jid[:8]}] DONE in {time.time() - t0:.1f}s -> {len(masks)} accurate timed tracks")
        JOBS[jid] = {
            "job_id": jid, "status": "done", "progress": 1.0,
            "stage": f"Found {len(masks)} timed text tracks", "masks": masks,
        }
    except Exception as ex:
        _log(f"[Detect {jid[:8]}] ERROR: {ex}\n{traceback.format_exc()[-400:]}")
        JOBS[jid] = {"job_id": jid, "status": "error", "error": f"Colab OCR failed: {str(ex)[:90]}"}
    finally:
        lock.release()

# =============================================================================
# Segment-Checkpointed, Resumable, Batched GPU Video Cleaning Pipeline
# =============================================================================

def _open_ffmpeg_segment_writer(seg_path: Path, w: int, h: int, fps: float):
    """Pipe raw BGR frames directly into NVIDIA NVENC (or fast libx264 fallback) — zero double-encoding!"""
    base = [
        "ffmpeg", "-y", "-hide_banner", "-loglevel", "error",
        "-f", "rawvideo", "-vcodec", "rawvideo", "-pix_fmt", "bgr24",
        "-s", f"{w}x{h}", "-r", f"{fps:.6f}", "-i", "-", "-an",
    ]
    if USE_NVENC:
        enc = ["-c:v", "h264_nvenc", "-preset", "p4", "-rc", "vbr", "-cq", "19", "-b:v", "0", "-pix_fmt", "yuv420p"]
    else:
        enc = ["-c:v", "libx264", "-preset", "fast", "-crf", "19", "-pix_fmt", "yuv420p"]
    cmd = base + enc + [str(seg_path)]
    return subprocess.Popen(cmd, stdin=subprocess.PIPE, stderr=subprocess.PIPE)

def _close_ffmpeg_writer(proc):
    if proc is None:
        return
    try:
        if proc.stdin:
            proc.stdin.close()
    except Exception:
        pass
    _, err = proc.communicate()
    if proc.returncode != 0:
        raise RuntimeError(f"FFmpeg segment encode error: {(err or b'').decode('utf-8', 'ignore')[:180]}")

def erase_worker(jid: str, video_sha: str, ip: Path, masks: list, model_name: str,
                 fpx: int, dpx: int, ts_ms: int, te_ms: int, force_restart: bool = False):
    lock = _acquire_job_lock(f"ers_{jid}")
    if not lock.acquire(blocking=False):
        return
    t0 = time.time()
    job_dir = ERASE_DIR / jid
    job_dir.mkdir(parents=True, exist_ok=True)
    state_file = job_dir / "state.json"
    out_mp4 = job_dir / "out.mp4"

    try:
        # 1. Instant cache hit if this exact video + masks + settings already finished!
        if not force_restart and out_mp4.exists() and out_mp4.stat().st_size > 1024:
            st = _read_json(state_file)
            if st and st.get("status") == "done":
                _log(f"[Erase {jid[:8]}] Instant cache hit! Returning finished video without re-rendering.")
                JOBS[jid] = {
                    "job_id": jid, "status": "done", "progress": 1.0,
                    "stage": "Cleaned (Cached on Colab T4)",
                    "download_url": f"/api/jobs/{jid}/result",
                }
                return

        if force_restart:
            for old_f in job_dir.glob("seg_*.mp4"):
                old_f.unlink(missing_ok=True)
            out_mp4.unlink(missing_ok=True)
            state_file.unlink(missing_ok=True)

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

        # 2. Load valid checkpoint segments so interrupted jobs resume right where they left off!
        resume_from_frame = 0
        segments = []
        prev_st = None if force_restart else _read_json(state_file)
        if prev_st and isinstance(prev_st.get("segments"), list):
            valid_segs = []
            for seg_info in prev_st["segments"]:
                sp = job_dir / seg_info["file"]
                if sp.exists() and sp.stat().st_size > 512:
                    valid_segs.append(seg_info)
                else:
                    break
            if valid_segs:
                segments = valid_segs
                resume_from_frame = int(valid_segs[-1]["end_frame"])
                _log(f"[Erase {jid[:8]}] RESUMING from checkpoint frame {resume_from_frame}/{tot} ({len(segments)} segments kept!)")

        # Asynchronous frame pre-fetcher thread keeps GPU 100% fed with zero decode stalls
        SEGMENT_FRAMES = 90  # Checkpoint every ~3s of video
        prefetch_q = queue.Queue(maxsize=max(24, GPU_BATCH_SIZE * 2))
        reader_err = {"err": None}

        def _reader_thread():
            try:
                manual_rot = None
                idx = 0
                last_tms = 0.0
                while True:
                    if idx < resume_from_frame:
                        if not cap.grab():
                            break
                        idx += 1
                        continue
                    ok, fr = cap.read()
                    if not ok or fr is None:
                        break
                    if manual_rot is None:
                        manual_rot = determine_manual_rotation(fr.shape, coded_w, coded_h, rot_cw)
                    if manual_rot:
                        fr = apply_rotation(fr, manual_rot)
                    pos_ms = float(cap.get(cv2.CAP_PROP_POS_MSEC))
                    fb_ms = (idx / fps) * 1000.0
                    tms = pos_ms if (pos_ms > 0.0 and pos_ms >= last_tms - 50.0) else fb_ms
                    last_tms = max(last_tms, tms)
                    prefetch_q.put((idx, tms, fr))
                    idx += 1
            except Exception as rx:
                reader_err["err"] = rx
            finally:
                prefetch_q.put(None)
                cap.release()

        threading.Thread(target=_reader_thread, daemon=True).start()

        _log(
            f"[Erase {jid[:8]}] Starting {model_name.upper()} on {GPU_NAME} "
            f"(expand={dpx}px, feather={fpx}px, masks={len(masks)}, batch={GPU_BATCH_SIZE}, "
            f"fp16={USE_FP16_LAMA}, nvenc={USE_NVENC}, resume={resume_from_frame}/{tot})"
        )

        w, h = 0, 0
        seg_idx = len(segments)
        seg_writer = None
        seg_path = None
        seg_start_frame = resume_from_frame
        seg_written = 0
        processed_total = resume_from_frame
        inpainted_total = 0
        temporal_cache = {}
        last_log_pct = -1

        batch_indices, batch_frames, batch_masks = [], [], []

        def _flush_batch():
            nonlocal seg_writer, seg_path, seg_idx, seg_start_frame, seg_written, processed_total, inpainted_total, last_log_pct
            if not batch_frames:
                return
            cleaned_frames = inpaint_frames_batch(batch_frames, batch_masks, model_name, fpx, dpx, temporal_cache)
            inpainted_total += sum(1 for m in batch_masks if m is not None)
            for f_idx, c_fr in zip(batch_indices, cleaned_frames):
                if seg_writer is None:
                    seg_path = job_dir / f"seg_{seg_idx:04d}.mp4"
                    seg_start_frame = f_idx
                    seg_written = 0
                    seg_writer = _open_ffmpeg_segment_writer(seg_path, w, h, fps)
                seg_writer.stdin.write(c_fr.tobytes())
                seg_written += 1
                processed_total = f_idx + 1

                if seg_written >= SEGMENT_FRAMES:
                    _close_ffmpeg_writer(seg_writer)
                    seg_writer = None
                    segments.append({"file": seg_path.name, "start_frame": seg_start_frame, "end_frame": processed_total})
                    seg_idx += 1
                    _atomic_write_json(state_file, {
                        "job_id": jid, "video_sha": video_sha, "status": "processing",
                        "settings": {"model": model_name, "feather_px": fpx, "dilate_px": dpx},
                        "segments": segments, "completed_frames": processed_total, "total_frames": tot,
                    })

            batch_indices.clear()
            batch_frames.clear()
            batch_masks.clear()

            prog = round(0.08 + 0.82 * min(1.0, processed_total / tot), 2)
            elapsed_now = max(0.1, time.time() - t0)
            cur_fps = max(0.1, (processed_total - resume_from_frame) / elapsed_now)
            gpu_tag = "T4 GPU" if USE_CUDA else "CPU"
            JOBS[jid] = {
                "job_id": jid, "status": "processing", "progress": prog,
                "stage": f"{gpu_tag} {model_name.upper()} · Fth {fpx}px · Exp {dpx}px · {processed_total}/{tot} ({cur_fps:.1f} fps)",
            }
            pct = int(prog * 100)
            if pct >= last_log_pct + 12:
                last_log_pct = pct
                _log(f"[Erase {jid[:8]}] {processed_total}/{tot} ({pct}%) · {cur_fps:.1f} fps · bs={GPU_BATCH_SIZE} · fth={fpx} exp={dpx} · {_query_nvidia_smi()}")

        while True:
            item = prefetch_q.get()
            if item is None:
                break
            f_idx, tms, fr = item
            if w == 0:
                h, w = fr.shape[:2]
                # Ensure even dimensions for H.264 yuv420p / NVENC
                if w % 2 != 0 or h % 2 != 0:
                    w, h = (w // 2) * 2, (h // 2) * 2
            if fr.shape[1] != w or fr.shape[0] != h:
                fr = cv2.resize(fr, (w, h), interpolation=cv2.INTER_AREA)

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
                batch_indices.append(f_idx)
                batch_frames.append(fr)
                batch_masks.append(mk)
                if len(batch_frames) >= GPU_BATCH_SIZE:
                    _flush_batch()
            else:
                processed_total = f_idx + 1

        _flush_batch()
        if reader_err["err"] is not None:
            raise reader_err["err"]

        if seg_writer is not None:
            _close_ffmpeg_writer(seg_writer)
            seg_writer = None
            segments.append({"file": seg_path.name, "start_frame": seg_start_frame, "end_frame": processed_total})
            _atomic_write_json(state_file, {
                "job_id": jid, "video_sha": video_sha, "status": "processing",
                "segments": segments, "completed_frames": processed_total, "total_frames": tot,
            })

        if USE_CUDA:
            torch.cuda.synchronize()

        if not segments:
            raise RuntimeError("No video frames in selected trim range")

        # 3. Lossless concat of all checkpoint segments + original AAC audio mux in < 1 second!
        JOBS[jid] = {"job_id": jid, "status": "processing", "progress": 0.93, "stage": "Muxing HD MP4 + Audio..."}
        concat_list = job_dir / "concat.txt"
        with open(concat_list, "w", encoding="utf-8") as cf:
            for s in segments:
                cf.write(f"file '{(job_dir / s['file']).as_posix()}'\n")

        tmp_out = job_dir / "out_tmp.mp4"
        ff = ["ffmpeg", "-y", "-hide_banner", "-loglevel", "error", "-f", "concat", "-safe", "0", "-i", str(concat_list)]
        if ts > 50.0 or te < dur_ms - 50.0:
            ff += ["-ss", f"{ts / 1000.0:.3f}", "-to", f"{te / 1000.0:.3f}"]
        ff += [
            "-i", str(ip), "-map", "0:v:0", "-map", "1:a?",
            "-c:v", "copy", "-metadata:s:v:0", "rotate=0",
            "-c:a", "aac", "-shortest", "-movflags", "+faststart", str(tmp_out),
        ]
        subprocess.run(ff, check=True, capture_output=True)
        os.replace(tmp_out, out_mp4)

        # Clean segment temp files once final out.mp4 is safely committed
        for s in segments:
            (job_dir / s["file"]).unlink(missing_ok=True)
        concat_list.unlink(missing_ok=True)

        _atomic_write_json(state_file, {
            "job_id": jid, "video_sha": video_sha, "status": "done",
            "completed_frames": processed_total, "total_frames": tot,
        })
        elapsed = time.time() - t0
        out_mb = out_mp4.stat().st_size / (1024 * 1024)
        avg_fps = max(0.1, (processed_total - resume_from_frame) / max(0.1, elapsed))
        _log(f"[Erase {jid[:8]}] DONE in {elapsed:.1f}s ({avg_fps:.1f} fps, {inpainted_total} GPU frames, {out_mb:.2f} MB) · {_query_nvidia_smi()}")
        JOBS[jid] = {
            "job_id": jid, "status": "done", "progress": 1.0, "stage": "Cleaned",
            "download_url": f"/api/jobs/{jid}/result",
        }
        _prune_cache_if_needed()
    except Exception as ex:
        _log(f"[Erase {jid[:8]}] ERROR (checkpoint saved at {len(segments) if 'segments' in locals() else 0} segs): {ex}")
        JOBS[jid] = {"job_id": jid, "status": "error", "error": f"Colab render paused (resumable): {str(ex)[:80]}"}
    finally:
        if USE_CUDA:
            try:
                torch.cuda.empty_cache()
            except Exception:
                pass
        lock.release()

# =============================================================================
# HTML Connect Cards & FastAPI Endpoints
# =============================================================================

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
color:#FAF2F4;font-family:sans-serif;max-width:520px">
<h3 style="margin:0 0 6px">GhostEraser • {gpu} Live</h3>
<div style="font-size:12px;color:#34D399;margin-bottom:12px">{hw_badge}</div>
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

class ExtDownloadReq(BaseModel):
    url: str
    format_id: str = ""

class CheckReq(BaseModel):
    video_sha256: str

_FMT_ID_RE = re.compile(r"^[a-zA-Z0-9_+./:*\[\]=,-]{0,80}$")

def _is_youtube_url(u: str) -> bool:
    lu = u.lower()
    return ("youtube.com" in lu) or ("youtu.be" in lu)

def _ytdlp_client_variants(su: str):
    """Return ordered yt-dlp arg profiles; YouTube Shorts/Watch use mobile player clients first to avoid datacenter IP blocks."""
    if _is_youtube_url(su):
        return [
            ["--extractor-args", "youtube:player_client=android,ios,mweb"],
            ["--extractor-args", "youtube:player_client=tv_embedded,web_creator"],
            [],
        ]
    return [[]]

def _ytdlp_extract_info(su: str) -> dict:
    last_err = ""
    for extra in _ytdlp_client_variants(su):
        cmd = ["yt-dlp", "--no-playlist", "--dump-single-json", "--no-warnings", "--no-check-certificates"] + extra + ["--", su]
        try:
            p = subprocess.run(cmd, capture_output=True, text=True, timeout=55)
            if p.returncode == 0 and p.stdout.strip():
                return json.loads(p.stdout)
            last_err = (p.stderr or p.stdout or "").strip()[-240:]
        except subprocess.TimeoutExpired:
            last_err = "yt-dlp timed out"
        except Exception as exc:
            last_err = str(exc)
    raise HTTPException(422, f"Extract failed: {last_err or 'Unsupported or private video'}")

def _quality_label_for_height(h: int) -> str:
    if h >= 2160:
        return "4K UHD"
    if h >= 1440:
        return "1440p QHD"
    if h >= 1080:
        return "1080p HD"
    if h >= 720:
        return "720p HD"
    if h >= 480:
        return "480p SD"
    if h >= 360:
        return "360p"
    return f"{h}p" if h > 0 else "Best HD"

def _build_extract_formats(info: dict, su: str):
    """Build clean deduplicated quality options (1080p, 720p, 480p, 360p) + whether Colab ffmpeg muxing is needed."""
    is_yt = _is_youtube_url(su) or "youtube" in str(info.get("extractor") or "").lower()
    raw_formats = info.get("formats") or []
    duration_s = float(info.get("duration") or 0.0)

    # Pick best audio size estimate for DASH merged size calculation
    audio_candidates = [
        f for f in raw_formats
        if f.get("acodec") not in (None, "none") and f.get("vcodec") in (None, "none")
    ]
    best_audio_bytes = 0
    if audio_candidates:
        audio_candidates.sort(key=lambda x: float(x.get("abr") or x.get("tbr") or 0.0))
        ba = audio_candidates[-1]
        best_audio_bytes = int(ba.get("filesize") or ba.get("filesize_approx") or (float(ba.get("abr") or 128.0) * 125.0 * duration_s))

    # Progressive streams (both video + audio in one URL)
    prog_streams = [
        f for f in raw_formats
        if f.get("url") and f.get("vcodec") not in (None, "none") and f.get("acodec") not in (None, "none")
    ]
    # All video streams (including 1080p/4K DASH video-only streams that Colab merges with audio!)
    video_streams = [
        f for f in raw_formats
        if f.get("vcodec") not in (None, "none") and int(f.get("height") or 0) > 0
    ]

    by_tier = {}
    for f in video_streams:
        w = int(f.get("width") or 0)
        h = int(f.get("height") or 0)
        short_edge = min(w, h) if (w > 0 and h > 0) else h
        tier = 2160 if short_edge >= 2160 else 1440 if short_edge >= 1440 else 1080 if short_edge >= 1080 else 720 if short_edge >= 720 else 480 if short_edge >= 480 else 360 if short_edge >= 360 else short_edge
        is_prog = f.get("acodec") not in (None, "none")
        est_sz = int(f.get("filesize") or f.get("filesize_approx") or (float(f.get("tbr") or 0.0) * 125.0 * duration_s))
        if not is_prog and est_sz > 0:
            est_sz += best_audio_bytes
        score = (2 if f.get("ext") == "mp4" else 1, 1 if is_prog else 0, float(f.get("tbr") or 0.0), est_sz)
        prev = by_tier.get(tier)
        if prev is None or score > prev[0]:
            fmt_id = f"bv*[height<={max(h, w)}]+ba/b[height<={max(h, w)}]/best" if is_yt else (
                str(f.get("format_id") or "") if is_prog else f"{f.get('format_id')}+bestaudio/best"
            )
            by_tier[tier] = (score, {
                "format_id": fmt_id,
                "quality_label": _quality_label_for_height(tier),
                "format_label": "MP4",
                "estimated_bytes": max(0, est_sz),
                "media_url": f.get("url") if (is_prog and not is_yt) else "",
                "needs_colab_download": True if (is_yt or not is_prog) else False,
            })

    out_formats = [item[1] for _, item in sorted(by_tier.items(), key=lambda kv: kv[0], reverse=True)][:5]
    if not out_formats:
        direct_url = info.get("url") or (prog_streams[-1]["url"] if prog_streams else "")
        out_formats = [{
            "format_id": "bestvideo+bestaudio/best" if is_yt else "best[ext=mp4]/best",
            "quality_label": "Best HD",
            "format_label": "MP4",
            "estimated_bytes": int(info.get("filesize") or info.get("filesize_approx") or 0),
            "media_url": "" if is_yt else direct_url,
            "needs_colab_download": True if (is_yt or not direct_url) else False,
        }]

    # Choose a safe preview / fallback direct URL (non-YouTube progressive or best direct stream)
    fallback_direct = ""
    if not is_yt:
        if info.get("url"):
            fallback_direct = info["url"]
        elif prog_streams:
            mp4_prog = [p for p in prog_streams if p.get("ext") == "mp4"]
            fallback_direct = (mp4_prog[-1] if mp4_prog else prog_streams[-1]).get("url") or ""

    return out_formats, fallback_direct, is_yt

@app.get("/health")
def health():
    return {
        "status": "ok",
        "gpu": f"Colab {GPU_NAME}",
        "cuda": USE_CUDA,
        "vram_mb": GPU_VRAM_TOTAL_MB,
        "batch_size": GPU_BATCH_SIZE,
        "fp16": USE_FP16_LAMA,
        "ocr_gpu": OCR_ON_GPU,
        "nvenc": USE_NVENC,
        "engine": "GhostEraser Batched T4 Big-LaMa + RapidOCR",
        "capabilities": ["detect", "erase", "extract", "extract_download", "models", "feather", "trim", "resume", "dedup"],
    }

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
    _log(f"App verified connection ({_query_nvidia_smi() or GPU_NAME})")
    return health()

@app.post("/api/media/check", dependencies=[Depends(verify)])
def check_media(req: CheckReq):
    """Lets Android check if Colab already has this video cached so retries/re-runs skip re-uploading!"""
    sha = _safe_hex_id(req.video_sha256, "video_sha256")
    mp = _media_path_for_sha(sha)
    return {"has_video": mp.exists() and mp.stat().st_size > 1024, "video_sha256": sha}

@app.post("/api/extract", dependencies=[Depends(verify)])
def extract(req: ExtReq):
    su = valid_url(req.url)
    _log(f"[Extract] Probing universal video URL via yt-dlp: {su[:90]}")
    info = _ytdlp_extract_info(su)
    formats, fallback_direct, is_yt = _build_extract_formats(info, su)
    needs_colab = is_yt or not bool(fallback_direct) or all(f.get("needs_colab_download") for f in formats)
    title = (info.get("title") or "Video").strip()[:100]
    _log(f"[Extract] Ready: '{title}' · {len(formats)} quality option(s) · colab_mux={needs_colab}")
    return {
        "title": title,
        "media_url": fallback_direct,
        "webpage_url": info.get("webpage_url") or su,
        "thumbnail_url": info.get("thumbnail") or "",
        "headers": info.get("http_headers") or {},
        "ext": "mp4",
        "needs_colab_download": needs_colab,
        "formats": formats,
    }

@app.post("/api/extract/download", dependencies=[Depends(verify)])
def extract_download(req: ExtDownloadReq):
    """
    Universal server-side HD downloader & FFmpeg MP4 muxer (YouTube Shorts, YouTube, TikTok, IG, Reddit, X, 1000+ sites).
    Downloads video+audio on Colab's gigabit network, merges into faststart MP4, and serves it over the authenticated tunnel!
    """
    su = valid_url(req.url)
    fmt = (req.format_id or "").strip()
    if fmt and not _FMT_ID_RE.match(fmt):
        raise HTTPException(400, "Invalid format selector")
    selector = fmt or "bv*[ext=mp4]+ba[ext=m4a]/bv*+ba/b[ext=mp4]/best"

    dl_id = hashlib.sha256(f"{su}|{selector}".encode("utf-8")).hexdigest()[:32]
    final_mp4 = DOWNLOADS_DIR / f"{dl_id}.mp4"
    meta_json = DOWNLOADS_DIR / f"{dl_id}.json"

    if final_mp4.exists() and final_mp4.stat().st_size > 4096:
        cached = _read_json(meta_json) or {}
        _log(f"[ExtractDL {dl_id[:8]}] Cache hit ({final_mp4.stat().st_size / (1024 * 1024):.2f} MB)")
        return {
            "download_url": f"/api/extract/files/{dl_id}",
            "title": cached.get("title") or "Video",
            "filesize": final_mp4.stat().st_size,
            "ext": "mp4",
        }

    _prune_cache_if_needed()
    out_tmpl = str(DOWNLOADS_DIR / f"{dl_id}.%(ext)s")
    _log(f"[ExtractDL {dl_id[:8]}] Downloading & muxing HD MP4 on Colab: {su[:85]}")

    last_err = ""
    success = False
    for extra in _ytdlp_client_variants(su):
        for old_p in DOWNLOADS_DIR.glob(f"{dl_id}.*"):
            old_p.unlink(missing_ok=True)
        cmd = [
            "yt-dlp", "--no-playlist", "--no-warnings", "--no-check-certificates",
            "-f", selector,
            "--merge-output-format", "mp4",
            "--remux-video", "mp4",
            "--postprocessor-args", "ffmpeg:-movflags +faststart",
            "-o", out_tmpl,
        ] + extra + ["--", su]
        try:
            p = subprocess.run(cmd, capture_output=True, text=True, timeout=180)
            if p.returncode == 0 and final_mp4.exists() and final_mp4.stat().st_size > 4096:
                success = True
                break
            # If yt-dlp produced another extension (e.g. mkv/webm), remux to mp4 cleanly
            alts = [x for x in DOWNLOADS_DIR.glob(f"{dl_id}.*") if x.suffix.lower() in (".mp4", ".mkv", ".webm", ".mov") and x.stat().st_size > 4096]
            if p.returncode == 0 and alts:
                if alts[0] != final_mp4:
                    subprocess.run(
                        ["ffmpeg", "-y", "-i", str(alts[0]), "-c:v", "copy", "-c:a", "aac", "-movflags", "+faststart", str(final_mp4)],
                        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=90,
                    )
                    alts[0].unlink(missing_ok=True)
                if final_mp4.exists() and final_mp4.stat().st_size > 4096:
                    success = True
                    break
            last_err = (p.stderr or p.stdout or "").strip()[-240:]
        except subprocess.TimeoutExpired:
            last_err = "Download timed out on Colab"
        except Exception as exc:
            last_err = str(exc)

    if not success:
        raise HTTPException(422, f"Colab download failed: {last_err or 'Could not fetch video stream'}")

    sz = final_mp4.stat().st_size
    _atomic_write_json(meta_json, {"dl_id": dl_id, "url": su, "filesize": sz})
    _log(f"[ExtractDL {dl_id[:8]}] Ready to stream to phone ({sz / (1024 * 1024):.2f} MB)")
    return {
        "download_url": f"/api/extract/files/{dl_id}",
        "title": "Video",
        "filesize": sz,
        "ext": "mp4",
    }

@app.get("/api/extract/files/{dl_id}", dependencies=[Depends(verify)])
def extract_file(dl_id: str):
    sid = _safe_hex_id(dl_id, "dl_id")
    fp = (DOWNLOADS_DIR / f"{sid}.mp4").resolve()
    if not str(fp).startswith(str(DOWNLOADS_DIR) + os.sep) or not fp.exists():
        raise HTTPException(404, "File not found")
    return FileResponse(str(fp), media_type="video/mp4", filename=f"ghosteraser_{sid[:8]}.mp4")

@app.post("/api/detect", dependencies=[Depends(verify)])
async def detect(
    bt: BackgroundTasks,
    video: UploadFile = File(default=None),
    video_sha256: str = Form(default=""),
    force_restart: bool = Form(default=False),
):
    if video is not None:
        sha, ip, tot = await _save_upload_dedup(video)
        _log(f"[Detect] Uploaded {tot / (1024 * 1024):.2f} MB (sha={sha[:10]})")
    elif video_sha256.strip():
        sha = _safe_hex_id(video_sha256, "video_sha256")
        ip = _media_path_for_sha(sha)
        if not ip.exists():
            raise HTTPException(404, "Cached video not found — please upload")
        _log(f"[Detect] Reusing cached video sha={sha[:10]} (0 MB upload!)")
    else:
        raise HTTPException(400, "Provide video file or video_sha256")

    jid = _compute_detect_job_key(sha)
    if not force_restart and jid in JOBS and JOBS[jid].get("status") in ("processing", "done"):
        return JOBS[jid]

    JOBS[jid] = {"job_id": jid, "status": "processing", "progress": 0.06, "stage": "Queued on Colab RapidOCR..."}
    bt.add_task(detect_worker, jid, sha, ip, force_restart)
    return JOBS[jid]

@app.post("/api/erase", dependencies=[Depends(verify)])
async def erase(
    bt: BackgroundTasks,
    video: UploadFile = File(default=None),
    video_sha256: str = Form(default=""),
    masks_json: str = Form(...),
    model: str = Form("lama"),
    feather_px: int = Form(9),
    dilate_px: int = Form(6),
    trim_start_ms: int = Form(0),
    trim_end_ms: int = Form(0),
    force_restart: bool = Form(default=False),
):
    if video is not None:
        sha, ip, tot = await _save_upload_dedup(video)
        _log(f"[Erase] Uploaded {tot / (1024 * 1024):.2f} MB (sha={sha[:10]})")
    elif video_sha256.strip():
        sha = _safe_hex_id(video_sha256, "video_sha256")
        ip = _media_path_for_sha(sha)
        if not ip.exists():
            raise HTTPException(404, "Cached video not found — please upload")
        _log(f"[Erase] Reusing cached video sha={sha[:10]} (0 MB upload!)")
    else:
        raise HTTPException(400, "Provide video file or video_sha256")

    masks = json.loads(masks_json)
    if not isinstance(masks, list) or len(masks) > 64:
        raise HTTPException(400, "Bad masks")
    sm = model.lower() if model.lower() in ("lama", "telea", "ns") else "lama"
    fpx = max(0, min(30, int(feather_px)))
    dpx = max(0, min(24, int(dilate_px)))
    ts_i = max(0, int(trim_start_ms))
    te_i = max(0, int(trim_end_ms))

    jid = _compute_erase_job_key(sha, masks, sm, fpx, dpx, ts_i, te_i)
    if not force_restart and jid in JOBS and JOBS[jid].get("status") in ("processing", "done"):
        _log(f"[Erase {jid[:8]}] Reattaching to existing {JOBS[jid].get('status')} job!")
        return JOBS[jid]

    JOBS[jid] = {"job_id": jid, "status": "processing", "progress": 0.05, "stage": f"Queued on T4 {sm.upper()}..."}
    bt.add_task(erase_worker, jid, sha, ip, masks, sm, fpx, dpx, ts_i, te_i, force_restart)
    return JOBS[jid]

@app.get("/api/jobs/{jid}", dependencies=[Depends(verify)])
def jstatus(jid: str):
    sj = _safe_hex_id(jid, "job_id")
    if sj not in JOBS:
        raise HTTPException(404, "Not found")
    return JOBS[sj]

@app.get("/api/jobs/{jid}/result", dependencies=[Depends(verify)])
def jres(jid: str):
    sj = _safe_hex_id(jid, "job_id")
    op = (ERASE_DIR / sj / "out.mp4").resolve()
    if not str(op).startswith(str(ERASE_DIR) + os.sep) or not op.exists():
        raise HTTPException(404, "Not ready")
    _log(f"[Erase {sj[:8]}] Streaming cleaned HD MP4 back to Android app ({op.stat().st_size / (1024 * 1024):.2f} MB)")
    return FileResponse(str(op), media_type="video/mp4", filename=f"ghosteraser_{sj}.mp4")

# =============================================================================
# Boot Local FastAPI + Cloudflare Quick Tunnel
# =============================================================================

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

_log(f"4/5 FastAPI live on :{PORT} — opening Cloudflare HTTPS tunnel...")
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
    hw_badge = (
        f"CUDA T4 Active · {GPU_VRAM_TOTAL_MB} MB VRAM · Batch {GPU_BATCH_SIZE} · "
        f"{'FP16 Tensor Cores' if USE_FP16_LAMA else 'FP32 CUDA'} · "
        f"{'NVENC GPU Encode' if USE_NVENC else 'x264'} · "
        f"OCR {'GPU' if OCR_ON_GPU else 'CPU'} · Auto-Resume ON"
        if USE_CUDA else
        "CPU Mode — Switch Colab Runtime > Change runtime type > T4 GPU!"
    )
    display(HTML(CARD_HTML.format(
        gpu=_html.escape(GPU_NAME, quote=True),
        hw_badge=_html.escape(hw_badge, quote=True),
        dl=_html.escape(dl, quote=True),
        il=_html.escape(il, quote=True),
        pub=_html.escape(pub, quote=True),
        key=_html.escape(SESSION_KEY, quote=True),
    )))
    _log(f"5/5 READY! {hw_badge}")
    print(f"\nAPP LINK: {dl}\nBRIDGE LINK: {bridge}\nKEEP THIS TAB OPEN — LIVE GPU & CHECKPOINT LOGS APPEAR BELOW:", flush=True)
    while tp.poll() is None:
        time.sleep(15)
else:
    _log("Could not start Cloudflare tunnel. Please re-run this cell.")
