# OwnWise

OwnWise is a voice-first assistant for the things a household owns. It answers questions like "when does the scooter's warranty end?" or "when is the water purifier due for service?". Instead of filling forms, you say what happened: *"Add my blue scooter"*, *"My blue scooter's warranty expires on 30 November 2027"*, *"The purifier was serviced today, next service in six months"*. OwnWise turns that into a record you can check, saves it, and answers later questions out loud and on screen.

It is built for the **Everyday access for all** theme. Keeping track of warranties and services today means invoices in drawers, photos in a gallery and dates nobody remembers. Speaking is easier for more people than typing into forms.

## Run it

You need Docker Desktop (Windows or macOS) or Docker Engine with Compose v2 (Linux).

```
git clone <this repository>
cd <repository folder>
docker compose up
```

Open **http://localhost:8080**.

- No `.env` file and no API key is needed. Everything, including speech recognition, runs locally in the containers.
- The first start downloads the container images and the two voice models (about 1.2 GB) into a Docker volume, which takes a few minutes. The library, search and manual forms work straight away, and voice turns on when the models are ready. Later starts reuse the cache.
- The app starts with a fictional demo household: 46 assets across every category, with warranties (some expired), part replacements and service history, plus five deleted assets you can restore. Each clone gets its own copy in its own database. Use fictional details only: everyone who opens the same deployment sees the same records.
- Plan for about 8 GB of memory for Docker and 10 GB of free disk.

To stop it, press `Ctrl+C`, or run `docker compose down`. `docker compose down -v` also deletes the saved records and the model cache.

## Try it

1. Press the microphone in the voice bar and say *"Add my blue scooter"*. Check the proposed details, fill in what is missing and save.
2. Say *"My blue scooter's warranty expires on 30 November 2027"* and confirm with *"yes"*.
3. Say *"The blue scooter was serviced today, next service in six months"* and confirm.
4. Ask *"When does its warranty expire?"* or *"When is the next service?"*. The answer is spoken and shown, read from the saved record. A speaker button plays it again, and mutes it while it is speaking.
5. Say *"Change the colour of my blue scooter to red"*. The edit form opens with the change filled in. Say *"save"*.
6. Tap a category name in the library to see all its items on one page. Open an asset whose warranty has expired and choose *Add extended warranty*.
7. Open the same address on a second device connected to the same deployment. The scooter and its dates are there.

Everything can also be done by typing, so the app stays usable without a microphone or while the models load.

### Using a phone

On a phone, `localhost` is the phone itself. Browsers only allow the microphone on HTTPS pages, so point an HTTPS tunnel or local HTTPS proxy at port 8080 on the computer running OwnWise and open that address on the phone. Plain `http://<computer-ip>:8080` on the same Wi-Fi shows the library and forms, but the microphone stays off.

## Environment variables

All variables are optional. [`.env.example`](.env.example) lists them with their defaults. To change one, copy it to `.env` and edit the value.

| Variable | Default | Purpose |
| --- | --- | --- |
| `OWNWISE_PORT` | `8080` | Host port for the web app |
| `OWNWISE_DB_PASSWORD` | `ownwise-demo` | Password of the bundled PostgreSQL database, used only inside the Compose network |
| `OWNWISE_DELETED_ASSET_RETENTION_DAYS` | `90` | Days a deleted asset can be restored before it is removed |

No API keys are used.

## Built with

| Part | Technology |
| --- | --- |
| Web app | React 19, TypeScript, Vite |
| Server | Java 21, Spring Boot, Flyway |
| Database | PostgreSQL 17 |
| Voice | Python, FastAPI, faster-whisper (Whisper Base) for speech to text, Qwen2.5-1.5B-Instruct (llama.cpp) for understanding requests, the browser's own speech synthesis for spoken answers |

The models are open-weight and run on the CPU. Product pictures use MIT-licensed icons; see [`frontend/public/catalog/ICONS.md`](frontend/public/catalog/ICONS.md).
