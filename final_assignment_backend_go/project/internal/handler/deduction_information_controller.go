package handler

import (
	"log"
	"net/http"
	"strconv"

	"github.com/gin-gonic/gin"

	"final_assignment_backend_go/project/internal/domain"
)

// DeductionInformationController 控制器层
type DeductionInformationController struct {
	deductionService DeductionInformationService
}

// NewDeductionInformationController 构造函数
func NewDeductionInformationController(deductionService DeductionInformationService) *DeductionInformationController {
	return &DeductionInformationController{
		deductionService: deductionService,
	}
}

// RegisterRoutes 注册路由
func (c *DeductionInformationController) RegisterRoutes(r *gin.Engine) {
	group := r.Group("/api/deductions")

	group.POST("", c.CreateDeduction)
	group.GET("", c.GetAllDeductions)
	group.GET("/handler/:handler", c.GetDeductionsByHandler)
	group.GET("/timeRange", c.GetDeductionsByTimeRange)
	group.GET("/by-handler", c.SearchByHandler)
	group.GET("/by-time-range", c.SearchByDeductionTimeRange)
	group.GET("/driver/:driverId", c.GetDeductionsByDriver)
	group.GET("/offense/:offenseId", c.GetDeductionsByOffense)
	group.GET("/search/handler", c.SearchByHandler)
	group.GET("/search/status", c.SearchByStatus)
	group.GET("/search/time-range", c.SearchByDeductionTimeRange)
	group.GET("/:deductionId", c.GetDeductionById)
	group.PUT("/:deductionId", c.UpdateDeduction)
	group.DELETE("/:deductionId", c.DeleteDeduction)
}

// CreateDeduction 创建扣除记录（仅限管理员）
func (c *DeductionInformationController) CreateDeduction(ctx *gin.Context) {
	if !RequireWrite(ctx, ResourceDeductions) {
		return
	}
	var deduction domain.DeductionInformation
	idempotencyKey, ok := requireIdempotencyKey(ctx)
	if !ok {
		return
	}

	if err := ctx.ShouldBindJSON(&deduction); err != nil {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid input"})
		return
	}

	log.Printf("Attempting to create deduction with idempotency key: %s", idempotencyKey)
	if err := c.deductionService.CheckAndInsertIdempotency(idempotencyKey, &deduction, "create"); err != nil {
		writeLedgerError(ctx, err)
		return
	}
	log.Println("Deduction created successfully.")
	ctx.JSON(http.StatusCreated, apiOK(deduction))
}

// GetDeductionById 根据ID获取扣除记录
func (c *DeductionInformationController) GetDeductionById(ctx *gin.Context) {
	deductionId := ctx.Param("deductionId")

	deduction, err := c.deductionService.GetDeductionById(deductionId)
	if err != nil || !c.deductionService.CanAccess(ctx.GetString("username"), Unscoped(ctx, ResourceDeductions), deduction, requesterAccountIDs(ctx)...) {
		ctx.JSON(http.StatusNotFound, gin.H{"error": "deduction not found"})
		return
	}
	ctx.JSON(http.StatusOK, deduction)
}

// GetAllDeductions 获取所有扣除记录
func (c *DeductionInformationController) GetAllDeductions(ctx *gin.Context) {
	deductions, err := c.deductionService.ListForRequester(ctx.GetString("username"), Unscoped(ctx, ResourceDeductions), requesterAccountIDs(ctx)...)
	if err != nil {
		ctx.JSON(http.StatusInternalServerError, gin.H{"error": err.Error()})
		return
	}
	ctx.JSON(http.StatusOK, deductions)
}

// UpdateDeduction 更新扣除记录（仅限管理员）
func (c *DeductionInformationController) UpdateDeduction(ctx *gin.Context) {
	if !RequireWrite(ctx, ResourceDeductions) {
		return
	}
	deductionId := ctx.Param("deductionId")
	idempotencyKey := ctx.Query("idempotencyKey")

	var updated domain.DeductionInformation
	if err := ctx.ShouldBindJSON(&updated); err != nil {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid input"})
		return
	}

	existing, err := c.deductionService.GetDeductionById(deductionId)
	if err != nil {
		ctx.JSON(http.StatusNotFound, gin.H{"error": "deduction not found"})
		return
	}

	// 更新字段
	existing.Remarks = updated.Remarks
	existing.Handler = updated.Handler
	existing.DeductedPoints = updated.DeductedPoints
	existing.DeductionTime = updated.DeductionTime
	existing.Approver = updated.Approver

	if err := c.deductionService.CheckAndInsertIdempotency(idempotencyKey, existing, "update"); err != nil {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": err.Error()})
		return
	}

	ctx.JSON(http.StatusOK, apiOK(existing))
}

// DeleteDeduction 删除扣除记录（仅限管理员）
func (c *DeductionInformationController) DeleteDeduction(ctx *gin.Context) {
	if !RequireWrite(ctx, ResourceDeductions) {
		return
	}
	deductionId := ctx.Param("deductionId")

	if err := c.deductionService.DeleteDeduction(deductionId); err != nil {
		ctx.JSON(http.StatusNotFound, gin.H{"error": "deduction not found"})
		return
	}
	ctx.Status(http.StatusNoContent)
}

// GetDeductionsByHandler 根据处理人获取扣除记录
func (c *DeductionInformationController) GetDeductionsByHandler(ctx *gin.Context) {
	handler := ctx.Param("handler")
	deductions, err := c.deductionService.GetDeductionsByHandler(handler)
	if err != nil {
		ctx.JSON(http.StatusInternalServerError, gin.H{"error": err.Error()})
		return
	}
	ctx.JSON(http.StatusOK, c.deductionService.FilterForRequester(ctx.GetString("username"), Unscoped(ctx, ResourceDeductions), deductions, requesterAccountIDs(ctx)...))
}

// GetDeductionsByTimeRange 根据时间范围获取扣除记录
func (c *DeductionInformationController) GetDeductionsByTimeRange(ctx *gin.Context) {
	startStr := ctx.Query("startTime")
	endStr := ctx.Query("endTime")

	start, err1 := parseFlexibleTime(startStr)
	end, err2 := parseFlexibleTime(endStr)
	if err1 != nil || err2 != nil {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid time format"})
		return
	}

	deductions, err := c.deductionService.GetDeductionsByTimeRange(start, end)
	if err != nil {
		ctx.JSON(http.StatusInternalServerError, gin.H{"error": err.Error()})
		return
	}
	ctx.JSON(http.StatusOK, c.deductionService.FilterForRequester(ctx.GetString("username"), Unscoped(ctx, ResourceDeductions), deductions, requesterAccountIDs(ctx)...))
}

// SearchByHandler 按处理人搜索扣除记录
func (c *DeductionInformationController) SearchByHandler(ctx *gin.Context) {
	handler := ctx.Query("handler")
	maxSuggestions := suggestionLimit(ctx)

	log.Printf("Searching deductions by handler: %s, max=%d", handler, maxSuggestions)
	results, err := c.deductionService.SearchByHandler(handler, maxSuggestions)
	if err != nil {
		ctx.JSON(http.StatusInternalServerError, gin.H{"error": err.Error()})
		return
	}
	ctx.JSON(http.StatusOK, c.deductionService.FilterForRequester(ctx.GetString("username"), Unscoped(ctx, ResourceDeductions), results, requesterAccountIDs(ctx)...))
}

// SearchByDeductionTimeRange 按时间范围搜索扣除记录
func (c *DeductionInformationController) SearchByDeductionTimeRange(ctx *gin.Context) {
	startStr := ctx.Query("startTime")
	endStr := ctx.Query("endTime")
	maxSuggestions := suggestionLimit(ctx)

	start, err1 := parseFlexibleTime(startStr)
	end, err2 := parseFlexibleTime(endStr)
	if err1 != nil || err2 != nil {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid time format"})
		return
	}

	log.Printf("Searching deductions by time range: %s -> %s, max=%d", startStr, endStr, maxSuggestions)
	results, err := c.deductionService.SearchByDeductionTimeRange(start, end, maxSuggestions)
	if err != nil {
		ctx.JSON(http.StatusInternalServerError, gin.H{"error": err.Error()})
		return
	}
	ctx.JSON(http.StatusOK, c.deductionService.FilterForRequester(ctx.GetString("username"), Unscoped(ctx, ResourceDeductions), results, requesterAccountIDs(ctx)...))
}

func (c *DeductionInformationController) GetDeductionsByDriver(ctx *gin.Context) {
	driverID, err := strconv.Atoi(ctx.Param("driverId"))
	if err != nil || driverID <= 0 {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid driver id"})
		return
	}
	deductions, err := c.deductionService.ListForRequester(ctx.GetString("username"), Unscoped(ctx, ResourceDeductions), requesterAccountIDs(ctx)...)
	if err != nil {
		ctx.JSON(http.StatusInternalServerError, gin.H{"error": "failed to fetch deductions"})
		return
	}
	filtered := make([]domain.DeductionInformation, 0)
	for _, item := range deductions {
		if item.DriverID == driverID {
			filtered = append(filtered, item)
		}
	}
	ctx.JSON(http.StatusOK, filtered)
}

func (c *DeductionInformationController) GetDeductionsByOffense(ctx *gin.Context) {
	offenseID, err := strconv.Atoi(ctx.Param("offenseId"))
	if err != nil || offenseID <= 0 {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid offense id"})
		return
	}
	deductions, err := c.deductionService.ListForRequester(ctx.GetString("username"), Unscoped(ctx, ResourceDeductions), requesterAccountIDs(ctx)...)
	if err != nil {
		ctx.JSON(http.StatusInternalServerError, gin.H{"error": "failed to fetch deductions"})
		return
	}
	filtered := make([]domain.DeductionInformation, 0)
	for _, item := range deductions {
		if item.OffenseID == offenseID {
			filtered = append(filtered, item)
		}
	}
	ctx.JSON(http.StatusOK, filtered)
}

func (c *DeductionInformationController) SearchByStatus(ctx *gin.Context) {
	status := ctx.Query("status")
	deductions, err := c.deductionService.ListForRequester(ctx.GetString("username"), Unscoped(ctx, ResourceDeductions), requesterAccountIDs(ctx)...)
	if err != nil {
		ctx.JSON(http.StatusInternalServerError, gin.H{"error": "failed to fetch deductions"})
		return
	}
	filtered := make([]domain.DeductionInformation, 0)
	for _, item := range deductions {
		if status == "" || item.Status == status {
			filtered = append(filtered, item)
		}
	}
	ctx.JSON(http.StatusOK, filtered)
}

func suggestionLimit(ctx *gin.Context) int {
	for _, name := range []string{"size", "maxSuggestions"} {
		if raw := ctx.Query(name); raw != "" {
			if n, err := strconv.Atoi(raw); err == nil && n > 0 {
				return n
			}
		}
	}
	return 10
}
