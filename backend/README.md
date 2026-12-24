# GhostEraser 100% Free GPU Backend Options

Choose whichever **$0 GPU backend** you prefer—GhostEraser supports all three seamlessly!

---

## Option 1 — Google Colab Free T4 GPU (1-Tap In-App Connect — No Credit Card!)
1. Upload `backend/colab/GhostEraser_Colab_T4.ipynb` to your Google Drive (or GitHub) and open it once in [Google Colab](https://colab.research.google.com).
2. Copy your notebook's `https://colab.research.google.com/...` URL, open **GhostEraser**, tap **Connect Colab** in the top-right pill → **Set My Colab Notebook Link** → paste & save once.
3. Whenever you want T4 GPU erasing:
   - Tap **Connect Colab** → **Open Colab T4 in Browser**.
   - In Colab, tap the **Play ▶** button once (auto-installs dependencies, downloads `big-lama.pt`, starts FastAPI + Cloudflare HTTPS tunnel).
   - Tap the big **⚡ Connect GhostEraser App** button inside Colab — Android automatically jumps back into GhostEraser and connects!

---

## Option 2 — Hugging Face Spaces: Free Gradio + ZeroGPU (NVIDIA H200, Permanent URL)
1. Create a Space on [huggingface.co](https://huggingface.co) with **SDK: Gradio → Blank → Hardware: ZeroGPU (Free)**.
2. Upload the 4 files in `backend/huggingface/` (`README.md`, `packages.txt`, `requirements.txt`, `app.py`).
3. Add `GHOSTERASER_API_KEY` in Space **Settings → Variables and secrets**, and create a free Hugging Face **Read** token (`hf_...`).
4. Enter `GHOSTERASER_API_URL`, `GHOSTERASER_API_KEY`, and `GHOSTERASER_HF_TOKEN` in the **AI Studio Secrets panel**.

---

## Option 3 — Modal.com (Free $30/mo Serverless T4 GPU, Permanent URL)
1. Create a free account at [modal.com](https://modal.com) and run:
   ```bash
   pip install modal
   modal setup
   modal secret create ghosteraser-secret GHOSTERASER_API_KEY="replace-with-strong-key"
   modal deploy backend/modal/modal_app.py
   ```
2. Enter the printed `https://...modal.run` URL as `GHOSTERASER_API_URL` and your secret as `GHOSTERASER_API_KEY` in the **AI Studio Secrets panel**.
