#!/usr/bin/env bash
# ============================================================================
# 路 B：用 classic PAT(ghp_) 全自动完成「建私有仓库 → 密钥出库 → 推送 → 校验」
# 用法: ./phase1-push.sh ghp_xxxxxxxx
# 说明: 只推送代码与文档；签名密钥从版本控制移出（文件仍在磁盘与设备备份中）
# ============================================================================
set -uo pipefail
cd "$(dirname "$0")"

TOKEN="${1:-}"
REPO_SLUG="hongguo-hook"
[ -n "$TOKEN" ] || { echo "用法: $0 ghp_xxxxxxxx"; exit 1; }
case "$TOKEN" in ghp_*|github_pat_*) ;; *) echo "[!] 看起来不是 PAT（应以 ghp_ 或 github_pat_ 开头）";; esac

API="https://api.github.com"
AUTH=(-H "Authorization: Bearer $TOKEN" -H "Accept: application/vnd.github+json")

echo "[1/6] 验证 token …"
WHO=$(curl -s "${AUTH[@]}" "$API/user" | python3 -c "import sys,json;d=json.load(sys.stdin);print(d.get('login',''))" 2>/dev/null)
[ -n "$WHO" ] || { echo "[FATAL] token 无效"; exit 1; }
echo "      登录身份: $WHO"
SCOPES=$(curl -sI "${AUTH[@]}" "$API/user" | tr -d '\r' | sed -n 's/^x-oauth-scopes: //Ip')
echo "      scopes: ${SCOPES:-（空，可能是 fine-grained）}"
case "$SCOPES" in
  *repo*) echo "      ✓ 含 repo 权限" ;;
  "") echo "      ! 未返回 scopes，继续尝试，失败会明确报错" ;;
  *) echo "      ! scopes 不含 repo，建仓大概率 403" ;;
esac

echo "[2/6] 创建私有仓库 $WHO/$REPO_SLUG …"
CODE=$(curl -s -o /tmp/gh_create.json -w '%{http_code}' -X POST "${AUTH[@]}" \
  "$API/user/repos" -d "{\"name\":\"$REPO_SLUG\",\"private\":true,\"description\":\"红果净化 LSPosed 模块（治理版）\"}")
if [ "$CODE" = "201" ]; then
  echo "      已创建（私有）"
elif [ "$CODE" = "422" ]; then
  echo "      仓库已存在，继续"
else
  echo "      失败 HTTP $CODE"; head -c 300 /tmp/gh_create.json; echo; exit 2
fi

echo "[3/6] 把签名密钥移出版本控制（文件保留在磁盘）"
if git ls-files --error-unmatch "hongguo-hook/keystore/redguo-debug.keystore" >/dev/null 2>&1; then
  git rm --cached -q "hongguo-hook/keystore/redguo-debug.keystore"
  grep -q 'keystore/\*.keystore' .gitignore 2>/dev/null || \
    printf '\n# 签名密钥不入库（文件保留在磁盘与设备备份）\nhongguo-hook/keystore/*.keystore\n' >> .gitignore
  git add .gitignore
  git commit -q -m "security: 签名密钥移出版本控制（文件保留在磁盘与 /sdcard 备份）"
  echo "      已从索引移除并提交"
else
  echo "      索引里没有密钥，跳过"
fi

echo "[4/6] 配置 remote …"
git remote remove origin 2>/dev/null || true
git remote add origin "https://x-access-token:$TOKEN@github.com/$WHO/$REPO_SLUG.git"
git config --local --unset credential.helper 2>/dev/null || true
echo "      origin -> github.com/$WHO/$REPO_SLUG.git（URL 内嵌 token，push 后自动清理）"

echo "[5/6] 推送 main + tags …"
git push -u origin main 2>&1 | tail -3
git push origin --tags 2>&1 | tail -3

echo "[6/6] 清理与校验"
git remote set-url origin "https://github.com/$WHO/$REPO_SLUG.git"
git config --local credential.helper store
curl -s "${AUTH[@]}" "$API/repos/$WHO/$REPO_SLUG" | python3 -c "
import sys,json
d=json.load(sys.stdin)
if 'full_name' in d:
    print('      仓库:', d['full_name'], '| private=', d['private'], '| default_branch=', d.get('default_branch'))
    print('      地址:', d['html_url'])
else:
    print('      校验失败:', str(d)[:200])
"
echo "      origin 已恢复为无 token 的干净地址：$(git remote get-url origin)"
echo "[OK] 推送完成"
