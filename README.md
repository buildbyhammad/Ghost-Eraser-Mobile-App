# GhostEraser

Mobile video caption & watermark remover powered by a Google Colab T4 GPU backend (RapidOCR + Big-LaMa / Telea / NS).

## Launch Backend in Google Colab

[![Open In Colab](https://colab.research.google.com/assets/colab-badge.svg)](https://colab.research.google.com/github/buildbyhammad/GhostEraser/blob/main/backend/colab/GhostEraser_Colab_T4.ipynb)

> If you pushed this project to a different GitHub repository or branch, replace `buildbyhammad/GhostEraser` (and `main`) in the link above with your repository path.

### Or Run in Any Existing Colab Cell (1-Line Command)

```python
import urllib.request
exec(urllib.request.urlopen("https://raw.githubusercontent.com/buildbyhammad/GhostEraser/main/backend/colab/ghosteraser_colab_server.py").read().decode())
```

### Quick Setup
1. Open the notebook above (or paste the 1-line command into any Colab cell).
2. Set **Runtime → Change runtime type → T4 GPU**.
3. Tap **Run ▶** and wait for the green **GhostEraser Live** card.
4. Tap **Connect GhostEraser App** (or **Copy Link** and switch back to the app).

### Backend Files
- Notebook: [`backend/colab/GhostEraser_Colab_T4.ipynb`](backend/colab/GhostEraser_Colab_T4.ipynb)
- Server script: [`backend/colab/ghosteraser_colab_server.py`](backend/colab/ghosteraser_colab_server.py)
