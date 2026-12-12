# Setup guide for an agent: same models, same packages

Follow this guide top to bottom to rebuild the Post Manager environment on a new Linux PC: the same AI models, packages and build tools.
Every step can be checked, and the check is given after it.
These versions were taken from the working PC in December 2026.

## 0. Rules before touching anything

- **Never lose user data.** The data lives in `~/.local/share/post-manager/post.db` (SQLite).
  Before every install or restart, back it up and check it:
  ```sh
  S=$(date +%Y%m%d-%H%M%S); D=~/.local/share/post-manager
  mkdir -p "$D/backups" && sqlite3 "$D/post.db" ".backup '$D/backups/prima-del-riavvio-$S.db'"
  sqlite3 "$D/post.db" "pragma integrity_check"   # must print: ok
  ```
- Never commit `post.db`, `application.properties`, API keys or e-mail addresses. **The repository is public.**
  Stage single files by name and never use `git add -A`. The tracked `target/` and `post.db` changes are never staged.
- Never print secrets. The keys `anthropic_api_key` and `scrapingbee_key` are in
  `~/.config/post-manager/application.properties`. To list the settings, hide the values:
  `sed -E 's/=.*/=<hidden>/' FILE`.
- Install a jar atomically: copy it to `Post-Manager.jar.new`, then `mv -f` it over the old one.
- Don't stop or restart a running Post Manager unless the user asks.
  To stop it, take the PID from the port: `ss -ltnp | grep ':47800 '`. Never stop it by matching a pattern.
- Test in a sandbox. Point `XDG_DATA_HOME` and `XDG_CONFIG_HOME` at a scratch folder that holds a copy of the database, never at the real one.

## 1. System packages (Ubuntu/Debian)

```sh
sudo apt install sqlite3 ffmpeg libreoffice libnotify-bin zip unzip git curl
```

| Package | Used for |
|---|---|
| `ffmpeg` | WebP images for the OCR, which are converted to PNG first |
| `libreoffice` (`soffice`) | importing .doc/.docx/.odt documents |
| `notify-send` (libnotify-bin) | desktop notifications |
| `sqlite3` | backups and checks of `post.db` |

## 2. Java and Maven (building the PC app)

There is no system Java. The build uses the JDK bundled with Android Studio and a local Maven.

- JDK: `/opt/android-studio/jbr` (OpenJDK **21.0.9**). The project compiles with `<release>17</release>`, so any JDK from 17 up works.
- Maven **3.9.9**, unpacked in `~/.cache/post-manager-build/apache-maven-3.9.9/`.
  Download it from https://archive.apache.org/dist/maven/maven-3/3.9.9/binaries/
- JavaFX comes from Maven (`javafx-controls`, `-fxml`, `-web`, `-graphics`, listed in `pom.xml`). Nothing else needs installing.

Build:
```sh
cd ~/Post-Manager
JAVA_HOME=/opt/android-studio/jbr ~/.cache/post-manager-build/apache-maven-3.9.9/bin/mvn -q package -DskipTests
# result: target/Post-Manager-1.0-SNAPSHOT.jar   (add -o for offline once ~/.m2 is filled)
```

Install and launch:
```sh
cp target/Post-Manager-1.0-SNAPSHOT.jar ~/.local/share/post-manager/Post-Manager.jar.new
mv -f ~/.local/share/post-manager/Post-Manager.jar.new ~/.local/share/post-manager/Post-Manager.jar
setsid nohup ~/.local/share/post-manager/post-manager.sh < /dev/null > /dev/null 2>&1 &
```

`post-manager.sh` is written by the app itself. It runs `/opt/android-studio/jbr/bin/java -jar ~/.local/share/post-manager/Post-Manager.jar`.

Check that it started: `ss -ltnp | grep ':47800 '` shows a java process. Port 47800 is the phone sync and 47801 is PC↔PC sync.

## 3. Ollama and the models

Install Ollama (https://ollama.com/download). The working PC runs version **0.17.7**.
It listens on `http://127.0.0.1:11434`. The app reads `ollama_url` from the settings, or the `OLLAMA_BASE_URL` environment variable.

Pull exactly these tags:

```sh
ollama pull qwen2.5vl:3b                          # OCR: Testo da un'immagine
ollama pull qwen3-embedding:0.6b                  # vectors for the marxist.com search (Assistente)
ollama pull ministral-3:8b-instruct-2512-q4_K_M   # default chat model (Assistente, RAG)
ollama pull nomic-embed-text                      # vectors for the strike watcher (StrikeEventStore)
# optional, they can be chosen in Impostazioni as chat model (setting "ollama_model"):
ollama pull llama3.2:3b
ollama pull mistral-small:24b
```

Check with `ollama list`. The IDs must match the working PC:

| Model | ID | Size | Defined in |
|---|---|---|---|
| `qwen2.5vl:3b` | fb90415cde1e | 3.2 GB | `assistant/ImageText.java` DEFAULT_MODEL |
| `qwen3-embedding:0.6b` | ac6da0dfba84 | 639 MB | DEFAULT_EMBEDDING_MODEL, `info.json` of the index |
| `ministral-3:8b-instruct-2512-q4_K_M` | 1922accd5827 | 6.0 GB | DEFAULT_CHAT_MODEL |
| `nomic-embed-text:latest` | 0a109f422b47 | 274 MB | `integrations/ai/OllamaClient.java` EMBEDDING_MODEL |
| `marxist-qwen3:8b` | 817621af4d55 | 5.0 GB | `assistant/MarxistAssistant.java` TRAINED_MODEL (see section 4) |
| `llama3.2:3b` | a80c4f17acd5 | 2.0 GB | optional |
| `mistral-small:24b` | 8039dd90c113 | 14 GB | optional |

OCR settings, which can be overridden with environment variables:

| Variable | Default | Meaning |
|---|---|---|
| `OCR_MODEL` | `qwen2.5vl:3b` | model used for the OCR |
| `OCR_MAX_SIDE` | `1024` | longest side of the image, in pixels |

The timeout is 300 s. With no graphics card, a 1024 px image takes about 2 minutes. 800 px takes about 1 minute and 1200 px about 3.

Memory: the 8B models need about 6 GB free, and `qwen2.5vl:3b` needs about 10 GB while it reads an image.

## 4. The trained model `marxist-qwen3:8b` (cannot be pulled)

This model is Qwen3-8B fine-tuned with LoRA (Unsloth, on Colab) on 3000 marxist.com articles, then exported as GGUF **Q4_K_M**.
The registry doesn't have it. Rebuild it from the GGUF file:

1. Get `Qwen3-8B.Q4_K_M.gguf`. It is in the owner's Google Drive training folder; ask the user for it.
   To confirm it is the same file, run `sha256sum Qwen3-8B.Q4_K_M.gguf`. It must be
   `adc023d5b1bdd0f1463f930bd87c1a179ead0052aa99138a2ac64a980f9d4f2c`.
2. Put it next to `tools/marxist-ai/Modelfile` and run:
   ```sh
   cd tools/marxist-ai && ollama create marxist-qwen3:8b -f Modelfile
   ```
   The Modelfile adds the empty `<think></think>` block the model saw in training. Don't change it.
3. Check: `ollama list` shows `marxist-qwen3:8b`.

## 5. The marxist.com search index

The Assistente searches 154,233 passages of 1024 dimensions, made with `Qwen/Qwen3-Embedding-0.6B` and normalized.

- Files: `~/.local/share/post-manager/marxist-ai/` contains `passaggi.jsonl`, `embeddings.npy` and `info.json`.
  `miei-documenti.json` is the index of the user's own documents and is rebuilt by the app.
- **Option A (fastest):** copy that folder from the working PC. It is user data, so don't commit it.
- **Option B:** install it from the Colab `index/` folder, which holds `chunks.parquet`, `embeddings.npy` and `info.json`:
  ```sh
  pip install numpy pyarrow
  python3 tools/marxist-ai/installa_indice.py FOLDER
  ```
- Check: `info.json` says `"ollama_model": "qwen3-embedding:0.6b"` and `"passages": 154233`.

Python on the working PC is Miniconda, Python 3.14. The only packages the app's tools need are `numpy` and `pyarrow`.

## 6. Settings (`~/.config/post-manager/application.properties`)

| Key | Meaning |
|---|---|
| `ai_engine` | which AI engine the app uses |
| `ollama_model` | chat model; empty means `ministral-3:8b-instruct-2512-q4_K_M` |
| `ollama_url` | Ollama address; empty means `http://127.0.0.1:11434` |
| `anthropic_api_key`, `scrapingbee_key` | secrets: ask the user and never print or commit them |

The `ANTHROPIC_API_KEY` environment variable can also be used. Without credit, the app runs only on the local Ollama models.

## 7. Phone app (separate repository, `~/AndroidStudioProjects/PostManagerMobile`)

- Android Studio and its JBR, Gradle **9.2.1** (wrapper), minSdk 26, targetSdk 36. No androidx.
- Build:
  ```sh
  JAVA_HOME=/opt/android-studio/jbr ./gradlew -q assembleDebug && JAVA_HOME=/opt/android-studio/jbr ./gradlew --stop -q
  ```
- The phone pairs with the PC over the LAN (port 47800) using a pairing code. The AI runs on the PC (`/api/ai/...`), so the phone needs no models.

## 8. Final check list

```sh
ollama list                                  # 7 models with the IDs above
ls ~/.local/share/post-manager/marxist-ai/   # passaggi.jsonl embeddings.npy info.json
ffmpeg -version | head -1; soffice --version
ss -ltnp | grep ':47800 '                    # app running
sqlite3 ~/.local/share/post-manager/post.db "pragma integrity_check"   # ok
```
