package appeal

import "strings"

func normalizeAppealType(raw string) string {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "information_error", "information", "info", "信息错误", "信息有误", "资料错误", "档案错误":
		return "Information_Error"
	case "equipment_error", "equipment", "device", "设备错误", "设备故障", "抓拍设备错误":
		return "Equipment_Error"
	case "judgment_error", "judgment", "fact", "事实申诉", "事实错误", "判定错误", "认定错误", "处罚错误":
		return "Judgment_Error"
	case "force_majeure", "force", "不可抗力", "特殊情况":
		return "Force_Majeure"
	default:
		return "Other"
	}
}
