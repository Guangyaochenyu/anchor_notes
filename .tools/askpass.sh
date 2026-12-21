#!/bin/sh
# 给 ssh 的 SSH_ASKPASS 用：密码从环境变量 SSHPASS 读，不写进文件。
printf '%s\n' "$SSHPASS"
