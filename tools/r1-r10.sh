#!/bin/bash
# R1~R10 自动回归（模拟器 / 真机都能跑）
#
# 覆盖「解析 → 去重 → 入账 → 分类 → 统计 → 退款 → 对账」的全部逻辑：
# 用 debug 包的注入通道伪造结构真实的 StatusBarNotification，走与系统回调完全相同的入口。
#
# 覆盖不到、必须真机 + 真实支付的：R1/R3 的真实字段结构、R6 的真实退款文案、
# R9 的国产 ROM 保活、R10 系统设置里手动开关。这几项脚本验的是逻辑分支，字段形状以真机样本为准。
#
# 用法：bash r1-r10.sh [--keep]     默认跑完还原测试前的数据库
# 前置：debug 包装好 + 通知使用权已授权
#   adb shell cmd notification allow_listener com.jzteam.ledger/com.jzteam.ledger.service.PayNotificationService

set -u
export PATH="$PATH:/d/Android/Sdk/platform-tools:/c/Android/Sdk/platform-tools:$HOME/Android/Sdk/platform-tools"
P=com.jzteam.ledger
KEEP=0
[ "${1:-}" = "--keep" ] && KEEP=1

ok=0; ng=0
pass() { ok=$((ok+1)); printf '  PASS  %-26s %s\n' "$1" "$2"; }
fail() { ng=$((ng+1)); printf '  FAIL  %-26s expect=%s actual=%s\n' "$1" "$2" "$3"; }
assert() { if [ "$2" = "$3" ]; then pass "$1" "$3"; else fail "$1" "$2" "$3"; fi; }
# ---- 查库：真机上很多 ROM 没有 sqlite3 二进制，退回到「拷库 + 本地查」----
# 模拟器/部分机型走设备内 sqlite3（快）；没有就每查一次把 db+wal 拷回本机用 python 查。
TMPQ="${TMPDIR:-/tmp}/r1r10q.$$"
mkdir -p "$TMPQ"
export PYTHONIOENCODING=utf-8

DEV_SQLITE3=0
adb shell "run-as $P sqlite3 --version" >/dev/null 2>&1 && DEV_SQLITE3=1

host_query() {
  python - "$TMPQ/x.db" "$1" <<'PY' 2>/dev/null
import sqlite3, sys
try:
    c = sqlite3.connect(sys.argv[1])
    r = c.execute(sys.argv[2]).fetchone()
    v = None if r is None else r[0]
    print("" if v is None else v)
except Exception:
    print("")
PY
}

q() {
  if [ "$DEV_SQLITE3" = 1 ]; then
    adb shell "run-as $P sqlite3 databases/xiaozhangben.db \"$1\"" 2>/dev/null | tr -d '\r'
  else
    command rm -f "$TMPQ/x.db" "$TMPQ/x.db-wal" 2>/dev/null
    adb shell "run-as $P cp databases/xiaozhangben.db files/q.db" >/dev/null 2>&1
    adb shell "run-as $P cp databases/xiaozhangben.db-wal files/q.db-wal" >/dev/null 2>&1
    adb exec-out "run-as $P cat files/q.db" > "$TMPQ/x.db" 2>/dev/null
    adb exec-out "run-as $P cat files/q.db-wal" > "$TMPQ/x.db-wal" 2>/dev/null
    host_query "$1"
  fi
}

# 整条命令交给远端 shell 解析，值里的空格才不会被 adb 切断（这是最容易踩的一步）
inject() {
  local pkg="$1" key="$2" title="$3" text="$4" at="${5:-0}" lines="${6:-}" flags="${7:-}"
  local cmd="am broadcast -n $P/.service.DebugInjectReceiver -a $P.DEBUG_INJECT --es pkg $pkg --es key $key"
  [ -n "$title" ] && cmd="$cmd --es title \"$title\""
  [ -n "$text" ] && cmd="$cmd --es text \"$text\""
  [ -n "$lines" ] && cmd="$cmd --es lines \"$lines\""
  [ -n "$flags" ] && cmd="$cmd --es flags $flags"
  [ "$at" != "0" ] && cmd="$cmd --el at $at"
  adb shell "$cmd" >/dev/null 2>&1
}

listeners() { adb shell dumpsys notification --noredact | sed -n '/Live notification listeners/,/Snoozed/p' | grep -c "ComponentInfo{$P/"; }

snapshot() {
  adb shell "run-as $P cp databases/xiaozhangben.db files/r1r10-backup.db" 2>/dev/null
  adb shell "run-as $P cp databases/xiaozhangben.db-wal files/r1r10-backup.db-wal" 2>/dev/null
}
start_app() {
  # 只尝试拉起 UI，失败就算了（真机上 MainActivity exported=false，shell 直接 am start 会被拒）。
  # 刻意不用 monkey 兜底：本仓 v1.4 已接云端，登录态下启动会走同步、把刚清空的账单又拉回来，
  # 断言就全错了。注入器是广播，进程会由系统拉起，不需要 UI。
  # 要手看界面时自己 monkey 一下即可：
  #   adb shell monkey -p com.jzteam.ledger -c android.intent.category.LAUNCHER 1
  adb shell am start -n $P/.MainActivity >/dev/null 2>&1 || true
}

restore() {
  # 必须先停进程：SQLite 文件被进程打开时 rm/cp 只会换掉目录项，
  # 进程继续往已删除的 inode 里写，看起来像「还原没生效」
  adb shell am force-stop $P >/dev/null 2>&1
  sleep 1
  adb shell "run-as $P rm -f databases/xiaozhangben.db databases/xiaozhangben.db-wal databases/xiaozhangben.db-shm" 2>/dev/null
  adb shell "run-as $P cp files/r1r10-backup.db databases/xiaozhangben.db" 2>/dev/null
  adb shell "run-as $P cp files/r1r10-backup.db-wal databases/xiaozhangben.db-wal" 2>/dev/null
  adb shell "run-as $P rm -f files/r1r10-backup.db files/r1r10-backup.db-wal" 2>/dev/null
  start_app
}

[ "$KEEP" = "1" ] || snapshot
adb shell "run-as $P rm -f databases/xiaozhangben.db databases/xiaozhangben.db-wal databases/xiaozhangben.db-shm" 2>/dev/null
adb shell am force-stop $P
start_app
sleep 3
adb logcat -c
T=$(adb shell date +%s%3N | tr -d '\r')

echo "== R1 微信向商户付款"
inject com.tencent.mm r1 "微信支付凭证" "付款给星巴克 23.00元" $T
sleep 2
assert "R1 笔数"      1      "$(q 'select count(*) from bill')"
assert "R1 金额(分)"  2300   "$(q 'select amount from bill where id=1')"
assert "R1 商户"      星巴克 "$(q 'select merchant from bill where id=1')"
assert "R1 分类"      餐饮   "$(q 'select category from bill where id=1')"
assert "R1 状态"      1      "$(q 'select status from bill where id=1')"

echo "== R2 转账 / 红包 / 收款"
inject com.tencent.mm r2a "微信支付凭证" "你向张三转账50.00元" $((T+10000)); sleep 2
inject com.tencent.mm r2b "微信红包" "你收到一个红包 100.00元" $((T+20000)); sleep 2
inject com.tencent.mm r2c "微信支付" "你已成功收款200.00元 来自李四" $((T+30000)); sleep 2
assert "R2 共 4 笔"      4    "$(q 'select count(*) from bill')"
assert "R2 转账 kind"    2    "$(q 'select kind from bill where amount=5000')"
assert "R2 红包 kind"    3    "$(q 'select kind from bill where amount=10000 and kind=3')"
assert "R2 收款 kind"    4    "$(q 'select kind from bill where amount=20000')"
assert "R2 支出合计(分)" 2300 "$(q 'select ifnull(sum(amount),0) from bill where type=0 and status=1 and kind not in (2,3)')"

echo "== R3 支付宝多行正文"
inject com.eg.android.AlipayGphone r3 "支付宝" "支付成功" $((T+40000)) "付款金额 45.50元|商户 麦当劳"
sleep 2
assert "R3 笔数"      5    "$(q 'select count(*) from bill')"
assert "R3 金额(分)"  4550 "$(q 'select amount from bill where id=5')"
assert "R3 商户"      麦当劳 "$(q 'select merchant from bill where id=5')"

echo "== R4 组摘要通知"
inject com.tencent.mm r4 "微信" "2条新消息" $((T+50000)) "" group; sleep 2
inject com.tencent.mm r4a "微信支付凭证" "付款给全家 5.00元" $((T+52000)); sleep 2
inject com.tencent.mm r4b "微信支付凭证" "付款给全家 6.00元" $((T+54000)); sleep 2
assert "R4 组摘要被丢弃"   0 "$(q 'select count(*) from bill where amount=0')"
assert "R4 子通知各记一笔"  7 "$(q 'select count(*) from bill')"

echo "== R5 同商户同金额连刷"
inject com.tencent.mm r5a "微信支付凭证" "付款给自动售货机 3.00元" $((T+60000)); sleep 2
inject com.tencent.mm r5b "微信支付凭证" "付款给自动售货机 3.00元" $((T+65000)); sleep 3
assert "R5 两笔都在"   2 "$(q "select count(*) from bill where amount=300")"
assert "R5 一笔待确认" 1 "$(q "select count(*) from bill where amount=300 and status=0")"
assert "R5 待确认原因" 1 "$(q "select count(*) from notify_event where state=2 and fail_reason like '%同金额%'")"

echo "== R6 退款关联原交易"
inject com.tencent.mm r6a "微信支付凭证" "付款给海底捞 100.00元" $((T+70000)); sleep 2
inject com.tencent.mm r6b "微信支付凭证" "海底捞 退款成功 ¥30.00" $((T+80000)); sleep 3
assert "R6 原单已退(分)"   3000 "$(q "select refunded_sum from bill where merchant='海底捞' and kind=0")"
assert "R6 退款单指向原单" 1    "$(q "select count(*) from bill where kind=1 and refund_of=(select sync_uuid from bill where merchant='海底捞' and kind=0)")"
assert "R6 退款不算收入"   0    "$(q 'select count(*) from bill where kind=1 and type=1')"
assert "R6 净支出(分)"     7000 "$(q "select ifnull(sum(case when kind=1 then -amount else amount end),0) from bill where merchant='海底捞' and type=0 and status=1")"

echo "== R7 同一通知内容更新"
inject com.tencent.mm r7 "微信支付凭证" "付款给肯德基 12.00元" $((T+90000)); sleep 2
inject com.tencent.mm r7 "微信支付凭证" "付款给肯德基 12.00元 支付成功" $((T+92000)); sleep 3
assert "R7 仍只一笔" 1 "$(q "select count(*) from bill where merchant='肯德基'")"

echo "== R8 微信隐藏通知详情（无金额）"
BEFORE=$(q 'select count(*) from bill')
inject com.tencent.mm r8 "微信支付" "你收到一条消息" $((T+100000)); sleep 2
assert "R8 不产生账单"   "$BEFORE" "$(q 'select count(*) from bill')"
assert "R8 记录失败原因" 1 "$(q "select count(*) from notify_event where state in (3,4) and pkg='com.tencent.mm' and id=(select max(id) from notify_event)")"

echo "== R9 进程被系统回收后仍工作"
adb shell am kill $P >/dev/null 2>&1
sleep 3
BEFORE=$(q 'select count(*) from bill')
inject com.tencent.mm r9 "微信支付凭证" "付款给罗森 8.00元" $((T+110000)); sleep 4
assert "R9 回收后能记" "$((BEFORE+1))" "$(q 'select count(*) from bill')"

echo
echo "账单总数：$(q 'select count(*) from bill')"
echo "本月支出：$(q "select ifnull(sum(case when kind=1 then -amount else amount end),0) from bill where type=0 and status=1 and kind not in (2,3)")分"

echo "== R10 关闭再开启通知使用权"
# 真机上 force-stop 过的进程，系统不会主动重绑 NLS（StopState），必须 App 自己 requestRebind。
# 模拟器上 allow_listener 即刻绑定，所以这段预热在模拟器上不会触发。
if [ "$(listeners)" = "0" ]; then
  # 实测（ColorOS/Android 17）：App 被 force-stop 后系统进入 StopState，不再主动绑定 NLS，
  # 光拉起进程也不绑；只有重新设置一次「通知使用权」才会绑。
  # 这里先建立绑定基线，再正式跑下方 关→开 的三条断言，语义不变（多一次基线建立）。
  echo "  (预热：监听未绑定，重设一次通知使用权建立基线)"
  adb shell cmd notification disallow_listener $P/$P.service.PayNotificationService >/dev/null 2>&1
  sleep 2
  adb shell cmd notification allow_listener $P/$P.service.PayNotificationService >/dev/null 2>&1
  sleep 5
fi
OFF_BEFORE=$(listeners)
adb shell cmd notification disallow_listener $P/$P.service.PayNotificationService >/dev/null 2>&1
sleep 5
OFF=$(listeners)
adb shell cmd notification allow_listener $P/$P.service.PayNotificationService >/dev/null 2>&1
sleep 5
ON=$(listeners)
assert "R10 关闭前是绑定的" 1 "$OFF_BEFORE"
assert "R10 关闭后解绑"     0 "$OFF"
assert "R10 重开后绑定"     1 "$ON"

echo
echo "合计：$ok 通过 / $ng 失败"
[ "$KEEP" = "1" ] || { restore; echo "已还原测试前的数据库"; }
command rm -rf "$TMPQ" 2>/dev/null
[ "$ng" = "0" ]
