# AI Companion (Live2D overlay + Gemini + screen vision)

## 1. Add your model (in the app, any time)
You don't need to put model files in the repo. Open the app and use **Character model**:
- **Add model from Drive link:** a public Drive folder ("Anyone with the link"), or a link to a .zip file.
- **Add model files:** pick the files from your phone (include the `.model3.json`, `.moc3`, the texture, and physics).
- **Add model folder:** pick the whole model folder (best choice, keeps the subfolders).

Each option replaces the current model. Restart the companion afterwards.
(Optional: model files placed in `app/src/main/assets/model/` as `model.model3.json`, `model.moc3`, `model.physics3.json`, `texture_00.png` are used when no model was added in the app.)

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

## Autonomous behavior (set in the app before pressing Start)
- **Wander:** Siro strolls to a new spot on the screen every 25-45 seconds. Dragging her stops it while you hold her.
- **Glance and comment:** every N minutes she takes a screenshot and may say something. The chat icon turns pink when she does. She stays quiet if nothing is interesting, and skips a glance if you chatted in the last minute. Each glance uses Gemini quota, so keep the interval at 5 minutes or more on the free tier.
