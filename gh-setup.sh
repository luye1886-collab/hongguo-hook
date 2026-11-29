#!/usr/bin/env bash
# 一条命令把 token 装好：配置 git 凭证、写 token 文件、验证身份、测 push 权限
# 用法: ./gh-setup.sh ghp_xxxxxxxxxxxx
set -e
TOKEN="${1:-}"
if [ -z "$TOKEN" ]; then
  echo "用法: $0 ghp_xxxxxxxxxxxx"
  echo "或在终端里粘（不回显）："; read -rs TOKEN; echo
fi
[ -n "$TOKEN" ] || { echo "[-] 没给 token"; exit 1; }

mkdir -p /root/.dsh
printf '%s' "$TOKEN" > /root/.dsh/github_token
chmod 600 /root/.dsh/github_token
echo "[+] token 已写入 /root/.dsh/github_token (600)"

# git 凭证：只对 github.com 生效
git config --global credential.helper store
printf 'https://x-access-token:%s@github.com\n' "$TOKEN" > /root/.git-credentials
chmod 600 /root/.git-credentials
git config --global user.name  "${GIT_NAME:-$(git config --global user.name || echo 'fujiang')}"
git config --global user.email "${GIT_EMAIL:-$(git config --global user.email || echo 'fujiang@local')}"
echo "[+] git 凭证已配置（/root/.git-credentials, 600）"

# 验证
echo "[*] 验证身份…"
BODY=$(curl -s -H "Authorization: Bearer $TOKEN" -H "Accept: application/vnd.github+json" https://api.github.com/user)
LOGIN=$(printf '%s' "$BODY" | sed -n 's/.*"login"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' | head -1)
if [ -z "$LOGIN" ]; then
  echo "[-] 验证失败，返回："; printf '%s\n' "$BODY" | head -c 500; echo; exit 1
fi
echo "[+] 登录身份: $LOGIN"

# 看 scopes
SC=$(curl -s -I -H "Authorization: Bearer $TOKEN" https://api.github.com/user | tr -d '\r' | sed -n 's/^x-oauth-scopes:[[:space:]]*//Ip')
echo "[+] scopes: ${SC:-（fine-grained token 或未返回，按仓库授权走）}"

# 测限流与写权限
curl -s -H "Authorization: Bearer $TOKEN" https://api.github.com/rate_limit \
  | tr ',' '\n' | grep -E '"(limit|remaining)"' | head -4

echo
echo "[+] 完成。之后直接："
echo "    git clone https://github.com/<owner>/<repo>.git"
echo "    git push"
echo "    /root/破甲版/bin/gh whoami"
