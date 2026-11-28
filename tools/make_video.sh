#!/bin/bash
# 用 2026-11-28 的空间截图做成说明片。
# 这不是连续录像,片头会说清楚。
set -euo pipefail
cd "$(dirname "$0")/.."
WORK="docs/video/build-1.0.0"
OUT="docs/video/armpal-demo-1.0.0.mp4"
mkdir -p "$WORK"
uv run --with pillow python3 tools/caption_frames.py

still() {
  local name="$1" src="$2" sec="$3"
  ffmpeg -y -loop 1 -i "$src" -r 30 -t "$sec" -c:v libx264 -pix_fmt yuv420p -an "$WORK/${name}.mp4" >/dev/null
}

still title "$WORK/title.jpg" 6
still s1 "$WORK/s1.jpg" 7
still s2 "$WORK/s2.jpg" 7
still s3 "$WORK/s3.jpg" 7
still s4 "$WORK/s4.jpg" 7
still s5 "$WORK/s5.jpg" 7
still s6 "$WORK/s6.jpg" 7
still end "$WORK/end.jpg" 6

say -v Tingting -r 168 -o "$WORK/narr.aiff" "臂伴。这是十一月二十八日的模拟器画面,不是连续录像。中间是今天练什么,左边看抬得够不够,右边是这七天。演示次数不写入统计。重新开始要再点一次。做错的时候,它会提示再抬高一点,而且不计次。做对才会计数。想停,就点暂停。数据只存在本机,不替代医疗建议。"

{
  printf "file '%s'\n" title.mp4 s1.mp4 s2.mp4 s3.mp4 s4.mp4 s5.mp4 s6.mp4 end.mp4
} > "$WORK/list.txt"
ffmpeg -y -f concat -safe 0 -i "$WORK/list.txt" -i "$WORK/narr.aiff" \
  -filter_complex "[1:a]apad=whole_dur=54[a]" -map 0:v -map "[a]" -t 54 \
  -c:v libx264 -pix_fmt yuv420p -c:a aac -b:a 96k "$OUT"
ffprobe -v error -show_entries format=duration,size -of default=nw=1 "$OUT"
ls -lh "$OUT"
