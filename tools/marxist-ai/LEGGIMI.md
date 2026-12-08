# Assistente marxist.com

Servizi › Assistente marxist.com... in Post Manager. It answers questions, writes articles, reworks a text,
and asks study questions using the marxist.com articles. There are three engines, and "Confronta tutti e tre"
runs them side by side on the same request:

- **Ricerca negli articoli + modello normale (RAG)**: the 5 closest passages (Qwen3-Embedding-0.6B) go in the prompt of the chat model chosen in the settings.
- **Modello addestrato**: Qwen3-8B fine-tuned with LoRA on 3000 articles (Colab, Unsloth), exported as GGUF Q4_K_M.
- **Modello addestrato + ricerca**: both together.

Each comparison is saved in `~/.local/share/post-manager/marxist-ai/confronti/`.

## Setup

1. Ollama with `ollama pull qwen3-embedding:0.6b` (vectors for the questions).
2. Trained model: put `Qwen3-8B.Q4_K_M.gguf` next to `Modelfile`, then run `ollama create marxist-qwen3:8b -f Modelfile`.
   The Modelfile adds the empty `<think></think>` block that the model saw during training.
3. Index: from the Colab `index/` folder, run `python3 installa_indice.py FOLDER` (needs `pyarrow`).

The 8B models need about 6 GB of free memory.
