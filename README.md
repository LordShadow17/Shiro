# AI Companion (Live2D overlay + Gemini + screen vision)

## 1. Add your model files
Put these 3 files in `app/src/main/assets/model/` (rename exactly like this):

| Your file | Rename to |
|---|---|
| `イラスト13.moc3` | `model.moc3` |
| `イラスト13.physics3.json` | `model.physics3.json` |
| `イラスト13.8192/texture_00.png` | `texture_00.png` |

`model.model3.json` is already included. The texture is kept at full size (8192px).

## 2. Build
1. Create a GitHub repo and upload everything in this folder (including the hidden `.github` folder).
2. Open the **Actions** tab. The "Build APK" run starts by itself.
3. When it finishes, open the run and download the **AICompanion-apk** artifact (a zip containing `app-debug.apk`).
4. Install the APK on your phone.

If the build fails, copy the red error lines from the Actions log and send them to Claude.

## 3. Use
1. Get a free API key from Google AI Studio and open the app.
2. Paste the key. Check which model your key can use (default: `gemini-2.5-flash`).
3. Press **Start companion**, then allow overlay and screen capture.
4. Tap the character to chat. Drag to move. Hold 2 seconds to quit.
5. "Screen: on" attaches a screenshot to each message.

## Chatting with Siro
- Tap Siro, then type or press **Mic** to talk to her (uses the phone's built-in speech recognition).
- Her replies show behind the chat icon at her top-right. The icon turns pink when there is a new message. Tap it to open or close the message.
- Her chat memory is saved on the phone. Use "Clear her memory" in the app to reset it.
