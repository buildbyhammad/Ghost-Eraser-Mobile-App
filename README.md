# GhostEraser

Mobile video caption & watermark remover powered by a Google Colab T4 GPU backend (RapidOCR + Big-LaMa / Telea / NS).

## 1-Click Launch in Google Colab

[![Open In Colab](https://colab.research.google.com/assets/colab-badge.svg)](https://colab.research.google.com/github/buildbyhammad/Ghost-Eraser-Mobile-App/blob/main/backend/colab/GhostEraser_Colab_T4.ipynb)

### Or Paste This 2-Line Command in Any Colab Cell

```python
import urllib.request
exec(urllib.request.urlopen("https://raw.githubusercontent.com/buildbyhammad/Ghost-Eraser-Mobile-App/main/backend/colab/ghosteraser_colab_server.py").read().decode("utf-8"))
```

### Quick Setup
1. Tap **Open In Colab** above (or paste the 2-line command into a Colab cell).
2. Set **Runtime → Change runtime type → T4 GPU**.
3. Tap **Run ▶** and wait for the green **GhostEraser Live** card.
4. Tap **Connect GhostEraser App** (or **Copy Link** and switch back to the app).

> **Tip:** If this repository is set to **Private**, either make it **Public** for the 2-line command above, or use the **Copy Command** button inside the GhostEraser app (which includes an automatic offline fallback if GitHub returns 404).

### Backend Files
- Notebook: [`backend/colab/GhostEraser_Colab_T4.ipynb`](backend/colab/GhostEraser_Colab_T4.ipynb)
- Server script: [`backend/colab/ghosteraser_colab_server.py`](backend/colab/ghosteraser_colab_server.py)
