# Product video

`demo.mp4`, `demo-poster.jpg` and `demo.gif` in `docs/assets` come from these scripts. To rebuild them on
a Mac with Xcode and ffmpeg (Python 3 with Pillow and NumPy):

```sh
docs/assets/video/record.sh /tmp/bugeye-video     # films each beat on the iPhone 17 Pro simulator
docs/assets/video/edit.py /tmp/bugeye-video       # cuts the video, the poster and the GIF
```

`record.sh` takes beat names to refilm only those (`record.sh /tmp/bugeye-video mock`). The beats and
captions are in `storyboard.md`; the tour is `DemoTourTests` in the example app's UI tests.

The Android clip (`demo-android.mp4`, `.gif` and `-poster.jpg`) is the same idea on the sample app, filmed on an
emulator: `record-android.sh /tmp/bugeye-android` writes `raw.mp4`, then `edit-android.py /tmp/bugeye-android/raw.mp4`
cuts it with this edit's background and type. It shows the bubble, Network, a mocked 500 and Share session.
