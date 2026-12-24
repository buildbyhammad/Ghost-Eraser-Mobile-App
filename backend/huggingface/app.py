import hmac
import ipaddress
import json
import os
import socket
import subprocess
import urllib.request
import uuid
from pathlib import Path
from typing import List, Optional
from urllib.parse import urlparse

import cv2
import gradio as gr
import numpy as np
import torch

try:
    import spaces
except ImportError:
    class _FallbackSpaces:
        @staticmethod
        def GPU(duration: int = 120):
            def decorator(fn):
                return fn
            return decorator
    spaces = _FallbackSpaces()

API_KEY = os.environ.get("GHOSTERASER_API_KEY", "").strip()
MODEL_URL = "https://github.com/enesmsahin/simple-lama-inpainting/releases/download/v0.1.0/big-lama.pt"
MODEL_DIR = Path("/tmp/ghosteraser_models").resolve()
MODEL_DIR.mkdir(parents=True, exist_ok=True)
MODEL_FILE = MODEL_DIR / "big-lama.pt"

WORKDIR = Path("/tmp/ghosteraser_jobs").resolve()
WORKDIR.mkdir(parents=True, exist_ok=True)

MAX_UPLOAD_BYTES = 150 * 1024 * 1024
_CPU_MODEL: Optional[torch.jit.ScriptModule] = None


def _ensure_model_downloaded() -> Path:
    if not MODEL_FILE.exists() or MODEL_FILE.stat().st_size < 10_000_000:
        tmp_path = MODEL_DIR / "big-lama.pt.tmp"
        urllib.request.urlretrieve(MODEL_URL, str(tmp_path))
        tmp_path.replace(MODEL_FILE)
    return MODEL_FILE


def _get_cpu_model() -> torch.jit.ScriptModule:
    """Download and load big-lama.pt strictly on CPU (ZeroGPU-safe: never touches CUDA outside @spaces.GPU)."""
    global _CPU_MODEL
    if _CPU_MODEL is None:
        model_path = _ensure_model_downloaded()
        _CPU_MODEL = torch.jit.load(str(model_path), map_location="cpu").eval()
    return _CPU_MODEL


# Pre-download weights on CPU during Space startup so first ZeroGPU job runs instantly.
try:
    _ensure_model_downloaded()
except Exception:
    pass


def _verify_api_key(provided_key: str) -> None:
    if API_KEY:
        if not provided_key or not hmac.compare_digest(provided_key.strip(), API_KEY):
            raise gr.Error("Invalid or missing API key")


def _validate_public_http_url(raw_url: str) -> str:
    parsed = urlparse(raw_url.strip())
    if parsed.scheme not in ("http", "https") or not parsed.hostname:
        raise gr.Error("Only public http/https URLs are allowed")
    hostname = parsed.hostname.lower()
    if hostname in ("localhost", "127.0.0.1", "::1", "0.0.0.0"):
        raise gr.Error("Private hostnames are not allowed")
    try:
        infos = socket.getaddrinfo(hostname, parsed.port or (443 if parsed.scheme == "https" else 80))
    except socket.gaierror:
        raise gr.Error("Unable to resolve host")
    for info in infos:
        ip_obj = ipaddress.ip_address(info[4][0])
        if (
            ip_obj.is_private
            or ip_obj.is_loopback
            or ip_obj.is_link_local
            or ip_obj.is_multicast
            or ip_obj.is_reserved
        ):
            raise gr.Error("Target IP range is not permitted")
    return raw_url.strip()


def _inpaint_frame_torch(model: torch.jit.ScriptModule, device: torch.device, frame_bgr: np.ndarray, mask_u8: np.ndarray) -> np.ndarray:
    h, w = frame_bgr.shape[:2]
    ys, xs = np.where(mask_u8 > 127)
    if len(xs) == 0:
        return frame_bgr

    pad = 96
    x1 = max(0, int(xs.min()) - pad)
    y1 = max(0, int(ys.min()) - pad)
    x2 = min(w, int(xs.max()) + pad)
    y2 = min(h, int(ys.max()) + pad)

    crop_bgr = frame_bgr[y1:y2, x1:x2]
    crop_mask = mask_u8[y1:y2, x1:x2]
    ch, cw = crop_bgr.shape[:2]

    # Resize local context patch to 512x512 (multiple of 8 required by LaMa FFC blocks)
    img_512 = cv2.resize(cv2.cvtColor(crop_bgr, cv2.COLOR_BGR2RGB), (512, 512), interpolation=cv2.INTER_AREA)
    msk_512 = cv2.resize(crop_mask, (512, 512), interpolation=cv2.INTER_NEAREST)

    img_t = torch.from_numpy(img_512).permute(2, 0, 1).unsqueeze(0).float().div_(255.0).to(device)
    msk_t = torch.from_numpy((msk_512 > 127).astype(np.float32)).unsqueeze(0).unsqueeze(0).to(device)

    with torch.inference_mode():
        pred = model(img_t, msk_t)[0].detach().cpu().permute(1, 2, 0).numpy()

    if pred.max() <= 1.5:
        pred = pred * 255.0
    pred_u8 = np.clip(pred, 0, 255).astype(np.uint8)
    pred_bgr = cv2.resize(cv2.cvtColor(pred_u8, cv2.COLOR_RGB2BGR), (cw, ch), interpolation=cv2.INTER_LINEAR)

    soft_mask = cv2.GaussianBlur(crop_mask, (9, 9), 0).astype(np.float32)[..., None] / 255.0
    blended = (pred_bgr.astype(np.float32) * soft_mask + crop_bgr.astype(np.float32) * (1.0 - soft_mask)).astype(np.uint8)

    out = frame_bgr.copy()
    out[y1:y2, x1:x2] = blended
    return out


def health_check() -> str:
    return json.dumps({
        "status": "ok",
        "gpu": "HF ZeroGPU H200 (Free)",
        "engine": "GhostEraser LaMa PyTorch",
    })


def extract_media(url: str, api_key: str = "") -> str:
    _verify_api_key(api_key)
    safe_url = _validate_public_http_url(url)
    cmd = [
        "yt-dlp",
        "--no-playlist",
        "-f",
        "best[ext=mp4]/best",
        "--dump-single-json",
        "--no-warnings",
        "--",
        safe_url,
    ]
    proc = subprocess.run(cmd, capture_output=True, text=True, timeout=45)
    if proc.returncode != 0 or not proc.stdout.strip():
        raise gr.Error("Could not extract stream on server; use in-app IDM sniffer.")
    info = json.loads(proc.stdout)
    direct_url = info.get("url")
    if not direct_url:
        formats = info.get("formats") or []
        mp4s = [f for f in formats if f.get("url") and f.get("ext") == "mp4" and f.get("vcodec") != "none"]
        if mp4s:
            direct_url = mp4s[-1]["url"]
    if not direct_url:
        raise gr.Error("No playable video URL found")
    return json.dumps({
        "title": info.get("title") or "Extracted Video",
        "media_url": direct_url,
        "headers": info.get("http_headers") or {},
        "ext": info.get("ext") or "mp4",
    })


@spaces.GPU(duration=120)
def erase_video(video_file: Optional[str], masks_json: str, api_key: str = "", progress=gr.Progress()) -> str:
    _verify_api_key(api_key)
    if not video_file or not os.path.exists(video_file):
        raise gr.Error("No input video provided")
    if os.path.getsize(video_file) > MAX_UPLOAD_BYTES:
        raise gr.Error("Video exceeds 150 MB limit")

    try:
        masks: List[dict] = json.loads(masks_json)
        if not isinstance(masks, list) or len(masks) > 64:
            raise ValueError("Invalid masks payload")
    except Exception:
        raise gr.Error("Invalid masks_json")

    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    model = _get_cpu_model().to(device)

    job_id = uuid.uuid4().hex
    raw_video = (WORKDIR / f"raw_{job_id}.mp4").resolve()
    out_video = (WORKDIR / f"out_{job_id}.mp4").resolve()

    try:
        progress(0.06, desc="Decoding video frames...")
        cap = cv2.VideoCapture(video_file)
        fps = cap.get(cv2.CAP_PROP_FPS) or 30.0
        w = int(cap.get(cv2.CAP_PROP_FRAME_WIDTH))
        h = int(cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
        total = max(1, int(cap.get(cv2.CAP_PROP_FRAME_COUNT)))

        writer = cv2.VideoWriter(str(raw_video), cv2.VideoWriter_fourcc(*"mp4v"), fps, (w, h))
        idx = 0
        while True:
            ok, frame = cap.read()
            if not ok:
                break
            t_ms = (idx / fps) * 1000.0
            mask_img = None
            for m in masks:
                if float(m.get("start_ms", 0)) <= t_ms <= float(m.get("end_ms", 0)):
                    if mask_img is None:
                        mask_img = np.zeros((h, w), dtype=np.uint8)
                    x1 = max(0, int(float(m["x"]) * w))
                    y1 = max(0, int(float(m["y"]) * h))
                    x2 = min(w, int((float(m["x"]) + float(m["w"])) * w))
                    y2 = min(h, int((float(m["y"]) + float(m["h"])) * h))
                    cv2.rectangle(mask_img, (x1, y1), (x2, y2), 255, -1)

            if mask_img is not None:
                frame = _inpaint_frame_torch(model, device, frame, mask_img)

            writer.write(frame)
            idx += 1
            if idx % 10 == 0 or idx == total:
                progress(0.08 + 0.80 * (idx / total), desc=f"LaMa ZeroGPU reconstructing {idx}/{total}...")

        cap.release()
        writer.release()

        progress(0.92, desc="Encoding H.264 + audio...")
        subprocess.run(
            [
                "ffmpeg",
                "-y",
                "-i",
                str(raw_video),
                "-i",
                video_file,
                "-map",
                "0:v:0",
                "-map",
                "1:a?",
                "-c:v",
                "libx264",
                "-preset",
                "fast",
                "-crf",
                "20",
                "-pix_fmt",
                "yuv420p",
                "-c:a",
                "aac",
                "-movflags",
                "+faststart",
                str(out_video),
            ],
            check=True,
            capture_output=True,
        )
        progress(1.0, desc="Done!")
        return str(out_video)
    except gr.Error:
        raise
    except Exception:
        raise gr.Error("Neural video rendering failed")
    finally:
        if raw_video.exists():
            raw_video.unlink(missing_ok=True)


with gr.Blocks(title="GhostEraser ZeroGPU Neural Studio") as demo:
    gr.Markdown(
        "# GhostEraser ZeroGPU Neural Backend\n"
        f"**API Key Protection:** `{'Enabled' if API_KEY else 'Open (add GHOSTERASER_API_KEY in Space Secrets)'}`  \n"
        "Powered by **LaMa (`big-lama.pt`)** on Hugging Face **Free Gradio + ZeroGPU (NVIDIA H200)**."
    )

    with gr.Tab("Erase Video API"):
        in_video = gr.File(label="Input Video (.mp4)")
        in_masks = gr.Textbox(
            label="Masks JSON",
            value='[{"x":0.1,"y":0.75,"w":0.8,"h":0.18,"start_ms":0,"end_ms":10000}]',
        )
        in_key = gr.Textbox(label="API Key", type="password", value="")
        btn_erase = gr.Button("Run LaMa ZeroGPU Erase", variant="primary")
        out_video = gr.File(label="Clean Rendered Video (.mp4)")
        btn_erase.click(
            fn=erase_video,
            inputs=[in_video, in_masks, in_key],
            outputs=[out_video],
            api_name="erase_video",
        )

    with gr.Tab("Media Extract API"):
        ext_url = gr.Textbox(label="Public Video Page URL")
        ext_key = gr.Textbox(label="API Key", type="password", value="")
        btn_ext = gr.Button("Extract Direct Stream")
        ext_out = gr.Textbox(label="Result JSON")
        btn_ext.click(
            fn=extract_media,
            inputs=[ext_url, ext_key],
            outputs=[ext_out],
            api_name="extract_media",
        )

    with gr.Tab("Health"):
        btn_health = gr.Button("Check Backend Status")
        health_out = gr.Textbox(label="Health JSON")
        btn_health.click(fn=health_check, inputs=[], outputs=[health_out], api_name="health")

if __name__ == "__main__":
    demo.queue().launch(server_name="0.0.0.0", server_port=int(os.environ.get("PORT", "7860")))
