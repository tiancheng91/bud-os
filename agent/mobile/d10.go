package mobile

import "strings"

// Match whole utterances only. Never pull commands out of a quote or question.
func d10Control(text string) string {
	s := strings.Trim(text, " 。！!，,.")
	for _, prefix := range []string{"你好芽芽", "芽芽", "请", "帮我", "给我", "把"} {
		s = strings.TrimLeft(strings.TrimPrefix(s, prefix), " ，,")
	}
	s = strings.TrimSuffix(s, "吧")
	switch s {
	case "睡觉", "休息", "休眠", "晚安", "关闭芽芽", "退出芽芽":
		return "sleep_now"
	case "停", "停止", "停下", "停下来", "关掉", "安静", "安静点", "安静一下", "别放了", "不要放了", "不听了", "别说了", "闭嘴", "别播了", "别播放了", "不用放了", "退出播放器", "结束播放", "退出播放页":
		return "stop_all"
	case "暂停", "暂停一下", "暂停播放", "暂停音乐", "暂停儿歌", "暂停故事", "暂停歌曲", "等一下", "先暂停", "停一下":
		return "pause_now"
	}
	for _, target := range []string{"音乐", "歌", "歌曲", "儿歌", "故事", "播放", "播放器", "朗读", "课程"} {
		switch s {
		case "关闭" + target, "退出" + target, "停止" + target, "关掉" + target,
			"取消" + target, "停止播放" + target, target + "关掉", target + "关了",
			target + "停掉", target + "停了", "不听" + target + "了":
			return "stop_all"
		}
	}
	return ""
}
