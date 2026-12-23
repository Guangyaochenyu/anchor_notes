#!/bin/bash
# 并发分片下载 arm64 系统镜像，再拼起来校验 sha1。
URL=https://dl.google.com/android/repository/sys-img/google_apis/arm64-v8a-35_r09.zip
SIZE=1778933980
SHA1=16f5bceca236b2737008977c4aaf826e46a8de7d
N=8
D=/tmp/armdl

mkdir -p $D
cd $D
CHUNK=$(( (SIZE + N - 1) / N ))

for i in $(seq 0 $((N-1))); do
  start=$((i * CHUNK))
  end=$((start + CHUNK - 1))
  if [ $end -ge $SIZE ]; then end=$((SIZE - 1)); fi
  if [ -f part$i ] && [ $(stat -c%s part$i) -eq $((end - start + 1)) ]; then continue; fi
  echo start $i $start-$end
  ( for try in 1 2 3 4 5; do
      curl -sS --retry 3 --retry-delay 2 -r $start-$end -o part$i $URL && break
      echo retry $i $try; sleep 3
    done ) &
done
wait

cat part0 part1 part2 part3 part4 part5 part6 part7 > arm64-v8a-35_r09.zip
ls -l arm64-v8a-35_r09.zip
echo SHA1 $(sha1sum arm64-v8a-35_r09.zip | cut -d' ' -f1)
echo WANT $SHA1
