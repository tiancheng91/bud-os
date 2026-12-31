package mcp

import (
	"bud/tools"
	"charm.land/fantasy"
	"context"
	"encoding/json"
	"regexp"
	"strings"
)

const ControlName = "media_control"
const controlExamples = "media_control 只传 action。需要控制时不说话，不控制只输出无。停止、暂停、继续都控制当前播放器，不按音乐、儿歌或故事筛选。仅点播区分类别。stop 停播并回首页；pause 临时暂停；resume 原处续播；next 换下一首；previous 回上一首；sleep 明确让芽芽设备休眠。看动作对象。停止播放音乐、关掉儿歌→stop，音乐歇一会→pause，芽芽去休息→sleep，孩子要睡→无。关掉芽芽→sleep，不听了→stop，往下播→resume，换一个→next，退一首→previous。别放音乐了换个故事、别停、不要换、为什么停、转述、点播指定内容、多个动作→无。"

// These cues only choose the tool. They never select an action.
var mediaCue = regexp.MustCompile(`停|关|取消播放|退|换|切|跳过|接着|继续|续播|恢复|往下播|刚才|刚刚|上一|下一|前一|前面那一|回到|重来|另[一个]|别的|休眠|休息|歇|睡觉|安静|闭嘴|结束|不听|不放|不播|别.{0,3}[放播讲说]|不要.{0,3}[放播讲说]|到这|缓一缓|等等`)
var noControl = regexp.MustCompile(`[“”‘’「」《》"']|为什么|怎么|如何|意思|假如|如果|比如|说过|他说|她说|妈妈说|爸爸说|没让|取消暂停|然后|同时|或者|还是|先.+再(换|播|放|停|关)|(别放|不要放|不听|停止|关掉|关闭|停掉).{0,12}(换|再放|再播|再讲|接着放)|提醒|闹钟|麦克风|退出聊天|退出对话|结束对话|关闭应用|关机|设置|密码|音量|静音|什么时候|(我|宝宝|孩子|娃)(要|想|该)?睡觉|吗[？?]?$|(不要|不许|别|不用|不能|不想|不必|不准)(再|给我|去|把音乐|把歌|继续)*(停|暂停|换|切|关|退|休眠|跳|恢复|接着|睡|继续)`)

// A relative reference is not a song title.
var relativeTrack = regexp.MustCompile(`^(我)?想听(前面|刚才|上一|下一)那?一?(首|曲|个)(歌)?[。！!]?$`)

func RelativeTrack(q string) bool { return relativeTrack.MatchString(q) }

func ControlCandidate(q string) bool {
	return mediaCue.MatchString(q) && !noControl.MatchString(q)
}

type controlInput struct {
	Action string `json:"action"`
}

// Stage one selection; text, duplicate calls and incomplete responses cannot actuate.
func Control(ctx context.Context, q string, decide choose) (string, error) {
	var d decision
	tool := fantasy.NewAgentTool(ControlName, controlExamples, func(ctx context.Context, _ controlInput, call fantasy.ToolCall) (fantasy.ToolResponse, error) {
		var input controlInput
		dec := json.NewDecoder(strings.NewReader(call.Input))
		dec.DisallowUnknownFields()
		if ctx.Err() != nil || dec.Decode(&input) != nil {
			d.respond("")
			return fantasy.NewTextErrorResponse("拒绝"), nil
		}
		switch input.Action {
		case "stop", "pause", "resume", "next", "previous", "sleep":
			d.stage(call.ID, tools.Action{Op: input.Action})
			return fantasy.NewTextResponse("已选择"), nil
		default:
			d.respond("")
			return fantasy.NewTextErrorResponse("拒绝"), nil
		}
	})
	a, _, err := d.resolve(ctx, q, decide, tool)
	return a.Op, err
}
