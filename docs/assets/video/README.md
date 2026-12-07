# Product video

`demo.mp4`, `demo-poster.jpg` and `demo.gif` in `docs/assets` come from these scripts. To rebuild them on
a Mac with Xcode and ffmpeg (Python 3 with Pillow and NumPy):

```sh
docs/assets/video/record.sh /tmp/bugeye-video     # films each beat on the iPhone 17 Pro simulator
docs/assets/video/edit.py /tmp/bugeye-video       # cuts the video, the poster and the GIF
```

`record.sh` takes beat names to refilm only those (`record.sh /tmp/bugeye-video mock`). The beats and
captions are in `storyboard.md`; the tour is `DemoTourTests` in the example app's UI tests.
