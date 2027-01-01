package handler

import (
	"net/http"
	"strconv"
	"strings"
	"time"

	"github.com/gin-gonic/gin"

	"final_assignment_backend_go/project/internal/domain"
)

type OffenseInformationController struct {
	Service OffenseInformationService
}

// RegisterRoutes 注册路由
func (c *OffenseInformationController) RegisterRoutes(r *gin.RouterGroup) {
	api := r.Group("/api/offenses")

	api.POST("", c.createOffense)
	api.GET("", c.getAllOffenses)
	api.GET("/timeRange", c.getOffensesByTimeRange)
	api.GET("/by-offense-type", c.searchByOffenseType)
	api.GET("/by-driver-name", c.searchByDriverName)
	api.GET("/by-license-plate", c.searchByLicensePlate)
	api.GET("/driver/:driverId", c.getOffensesByDriver)
	api.GET("/vehicle/:vehicleId", c.getOffensesByVehicle)
	api.GET("/search/time-range", c.searchOffensesByTimeRange)
	api.GET("/search/code", c.searchOffensesByCode)
	api.GET("/search/status", c.searchOffensesByStatus)
	api.GET("/search/number", c.searchOffensesByNumber)
	api.GET("/search/location", c.searchOffensesByLocation)
	api.GET("/search/province", c.searchOffensesByProvince)
	api.GET("/search/city", c.searchOffensesByCity)
	api.GET("/search/notification", c.searchOffensesByNotification)
	api.GET("/search/agency", c.searchOffensesByAgency)
	api.GET("/search/fine-range", c.searchOffensesByFineRange)
	api.GET("/:offenseId", c.getOffenseByID)
	api.PUT("/:offenseId", c.updateOffense)
	api.DELETE("/:offenseId", c.deleteOffense)
}

// POST /api/offenses
func (c *OffenseInformationController) createOffense(ctx *gin.Context) {
	if !RequireWrite(ctx, ResourceOffenses) {
		return
	}
	var offense domain.OffenseInformation
	idempotencyKey, ok := requireIdempotencyKey(ctx)
	if !ok {
		return
	}

	if err := ctx.ShouldBindJSON(&offense); err != nil {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid request body"})
		return
	}

	if err := c.Service.CheckAndInsertIdempotency(idempotencyKey, &offense, "create"); err != nil {
		writeBusinessOrLedgerError(ctx, err)
		return
	}

	ctx.JSON(http.StatusCreated, gin.H{"success": true, "data": offense})
}

// GET /api/offenses/:offenseId
func (c *OffenseInformationController) getOffenseByID(ctx *gin.Context) {
	id, err := strconv.Atoi(ctx.Param("offenseId"))
	if err != nil {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid offense ID"})
		return
	}

	offense, err := c.Service.GetOffenseByID(id)
	if err != nil || !c.Service.CanAccess(ctx.GetString("username"), Unscoped(ctx, ResourceOffenses), offense, requesterAccountIDs(ctx)...) {
		ctx.JSON(http.StatusNotFound, gin.H{"error": "offense not found"})
		return
	}

	ctx.JSON(http.StatusOK, offense)
}

// GET /api/offenses
func (c *OffenseInformationController) getAllOffenses(ctx *gin.Context) {
	offenses, err := c.Service.ListForRequester(ctx.GetString("username"), Unscoped(ctx, ResourceOffenses), requesterAccountIDs(ctx)...)
	if err != nil {
		ctx.JSON(http.StatusInternalServerError, gin.H{"error": "failed to fetch offenses"})
		return
	}
	ctx.JSON(http.StatusOK, offenses)
}

// PUT /api/offenses/:offenseId
func (c *OffenseInformationController) updateOffense(ctx *gin.Context) {
	if !RequireWrite(ctx, ResourceOffenses) {
		return
	}
	id, err := strconv.Atoi(ctx.Param("offenseId"))
	if err != nil {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid offense ID"})
		return
	}

	var updated domain.OffenseInformation
	if err := ctx.ShouldBindJSON(&updated); err != nil {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid request body"})
		return
	}

	idempotencyKey, ok := requireIdempotencyKey(ctx)
	if !ok {
		return
	}
	updated.OffenseID = id

	if err := c.Service.CheckAndInsertIdempotency(idempotencyKey, &updated, "update"); err != nil {
		writeBusinessOrLedgerError(ctx, err)
		return
	}

	ctx.JSON(http.StatusOK, updated)
}

// DELETE /api/offenses/:offenseId
func (c *OffenseInformationController) deleteOffense(ctx *gin.Context) {
	if !RequireWrite(ctx, ResourceOffenses) {
		return
	}
	id, err := strconv.Atoi(ctx.Param("offenseId"))
	if err != nil {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid offense ID"})
		return
	}

	if err := c.Service.DeleteOffense(id); err != nil {
		ctx.JSON(http.StatusInternalServerError, gin.H{"error": "failed to delete offense"})
		return
	}

	ctx.Status(http.StatusNoContent)
}

// GET /api/offenses/timeRange
func (c *OffenseInformationController) getOffensesByTimeRange(ctx *gin.Context) {
	startStr := ctx.DefaultQuery("startTime", "1970-01-01")
	endStr := ctx.DefaultQuery("endTime", "2100-01-01")

	startTime, err := time.Parse("2006-01-02", startStr)
	if err != nil {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid startTime format"})
		return
	}
	endTime, err := time.Parse("2006-01-02", endStr)
	if err != nil {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid endTime format"})
		return
	}

	offenses, err := c.Service.GetOffensesByTimeRange(startTime, endTime)
	if err != nil {
		ctx.JSON(http.StatusInternalServerError, gin.H{"error": "query failed"})
		return
	}
	ctx.JSON(http.StatusOK, c.Service.FilterForRequester(ctx.GetString("username"), Unscoped(ctx, ResourceOffenses), offenses, requesterAccountIDs(ctx)...))
}

// GET /api/offenses/by-offense-type
func (c *OffenseInformationController) searchByOffenseType(ctx *gin.Context) {
	query := ctx.Query("query")
	page, _ := strconv.Atoi(ctx.DefaultQuery("page", "1"))
	size, _ := strconv.Atoi(ctx.DefaultQuery("size", "10"))

	results, err := c.Service.SearchByOffenseType(query, page, size)
	if err != nil {
		ctx.JSON(http.StatusInternalServerError, gin.H{"error": "query failed"})
		return
	}

	ctx.JSON(http.StatusOK, c.Service.FilterForRequester(ctx.GetString("username"), Unscoped(ctx, ResourceOffenses), results, requesterAccountIDs(ctx)...))
}

// GET /api/offenses/by-driver-name
func (c *OffenseInformationController) searchByDriverName(ctx *gin.Context) {
	query := ctx.Query("query")
	page, _ := strconv.Atoi(ctx.DefaultQuery("page", "1"))
	size, _ := strconv.Atoi(ctx.DefaultQuery("size", "10"))

	results, err := c.Service.SearchByDriverName(query, page, size)
	if err != nil {
		ctx.JSON(http.StatusInternalServerError, gin.H{"error": "query failed"})
		return
	}

	ctx.JSON(http.StatusOK, c.Service.FilterForRequester(ctx.GetString("username"), Unscoped(ctx, ResourceOffenses), results, requesterAccountIDs(ctx)...))
}

// GET /api/offenses/by-license-plate
func (c *OffenseInformationController) searchByLicensePlate(ctx *gin.Context) {
	query := ctx.Query("query")
	page, _ := strconv.Atoi(ctx.DefaultQuery("page", "1"))
	size, _ := strconv.Atoi(ctx.DefaultQuery("size", "10"))

	results, err := c.Service.SearchByLicensePlate(query, page, size)
	if err != nil {
		ctx.JSON(http.StatusInternalServerError, gin.H{"error": "query failed"})
		return
	}

	ctx.JSON(http.StatusOK, c.Service.FilterForRequester(ctx.GetString("username"), Unscoped(ctx, ResourceOffenses), results, requesterAccountIDs(ctx)...))
}

func (c *OffenseInformationController) getOffensesByDriver(ctx *gin.Context) {
	driverID, err := strconv.Atoi(ctx.Param("driverId"))
	if err != nil || driverID <= 0 {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid driver id"})
		return
	}
	offenses, err := c.Service.ListForRequester(ctx.GetString("username"), Unscoped(ctx, ResourceOffenses), requesterAccountIDs(ctx)...)
	if err != nil {
		ctx.JSON(http.StatusInternalServerError, gin.H{"error": "failed to fetch offenses"})
		return
	}
	filtered := make([]domain.OffenseInformation, 0)
	for _, item := range offenses {
		if item.DriverID != nil && *item.DriverID == driverID {
			filtered = append(filtered, item)
		}
	}
	ctx.JSON(http.StatusOK, filtered)
}

func (c *OffenseInformationController) getOffensesByVehicle(ctx *gin.Context) {
	vehicleID, err := strconv.Atoi(ctx.Param("vehicleId"))
	if err != nil || vehicleID <= 0 {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid vehicle id"})
		return
	}
	c.searchScoped(ctx, func(item domain.OffenseInformation) bool {
		return item.VehicleID == vehicleID
	})
}

func (c *OffenseInformationController) searchOffensesByTimeRange(ctx *gin.Context) {
	start, err1 := parseFlexibleTime(ctx.DefaultQuery("startTime", "1970-01-01"))
	endRaw := ctx.DefaultQuery("endTime", "2100-01-01")
	end, err2 := parseFlexibleTime(endRaw)
	if err1 != nil || err2 != nil {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid time format"})
		return
	}
	if len(strings.TrimSpace(endRaw)) == 10 {
		end = end.Add(24*time.Hour - time.Second)
	}
	c.searchScoped(ctx, func(item domain.OffenseInformation) bool {
		return !item.OffenseTime.Before(start) && !item.OffenseTime.After(end)
	})
}

func (c *OffenseInformationController) searchOffensesByCode(ctx *gin.Context) {
	query := firstOffenseQuery(ctx, "offenseCode", "query")
	c.searchScoped(ctx, func(item domain.OffenseInformation) bool {
		return containsFold(item.OffenseCode, query) || containsFold(item.OffenseType, query)
	})
}

func (c *OffenseInformationController) searchOffensesByStatus(ctx *gin.Context) {
	status := ctx.Query("status")
	c.searchScoped(ctx, func(item domain.OffenseInformation) bool {
		return strings.EqualFold(item.ProcessStatus, status)
	})
}

func (c *OffenseInformationController) searchOffensesByNumber(ctx *gin.Context) {
	query := ctx.Query("offenseNumber")
	c.searchScoped(ctx, func(item domain.OffenseInformation) bool {
		return containsFold(item.OffenseNumber, query)
	})
}

func (c *OffenseInformationController) searchOffensesByLocation(ctx *gin.Context) {
	query := ctx.Query("offenseLocation")
	c.searchScoped(ctx, func(item domain.OffenseInformation) bool {
		return containsFold(item.OffenseLocation, query)
	})
}

func (c *OffenseInformationController) searchOffensesByProvince(ctx *gin.Context) {
	query := ctx.Query("offenseProvince")
	c.searchScoped(ctx, func(item domain.OffenseInformation) bool {
		return containsFold(item.OffenseProvince, query)
	})
}

func (c *OffenseInformationController) searchOffensesByCity(ctx *gin.Context) {
	query := ctx.Query("offenseCity")
	c.searchScoped(ctx, func(item domain.OffenseInformation) bool {
		return containsFold(item.OffenseCity, query)
	})
}

func (c *OffenseInformationController) searchOffensesByNotification(ctx *gin.Context) {
	status := ctx.Query("notificationStatus")
	c.searchScoped(ctx, func(item domain.OffenseInformation) bool {
		return strings.EqualFold(item.NotificationStatus, status)
	})
}

func (c *OffenseInformationController) searchOffensesByAgency(ctx *gin.Context) {
	query := ctx.Query("enforcementAgency")
	c.searchScoped(ctx, func(item domain.OffenseInformation) bool {
		return containsFold(item.EnforcementAgency, query)
	})
}

func (c *OffenseInformationController) searchOffensesByFineRange(ctx *gin.Context) {
	minAmount, err1 := strconv.ParseFloat(ctx.DefaultQuery("minAmount", "0"), 64)
	maxAmount, err2 := strconv.ParseFloat(ctx.DefaultQuery("maxAmount", "100000"), 64)
	if err1 != nil || err2 != nil {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid fine range"})
		return
	}
	c.searchScoped(ctx, func(item domain.OffenseInformation) bool {
		return item.FineAmount >= minAmount && item.FineAmount <= maxAmount
	})
}

func (c *OffenseInformationController) searchScoped(ctx *gin.Context, match func(domain.OffenseInformation) bool) {
	offenses, err := c.Service.ListForRequester(ctx.GetString("username"), Unscoped(ctx, ResourceOffenses), requesterAccountIDs(ctx)...)
	if err != nil {
		ctx.JSON(http.StatusInternalServerError, gin.H{"error": "failed to fetch offenses"})
		return
	}
	filtered := make([]domain.OffenseInformation, 0)
	for _, item := range offenses {
		if match(item) {
			filtered = append(filtered, item)
		}
	}
	ctx.JSON(http.StatusOK, filtered)
}

func firstOffenseQuery(ctx *gin.Context, names ...string) string {
	for _, name := range names {
		if value := strings.TrimSpace(ctx.Query(name)); value != "" {
			return value
		}
	}
	return ""
}

func containsFold(value, query string) bool {
	query = strings.TrimSpace(query)
	if query == "" {
		return true
	}
	return strings.Contains(strings.ToLower(value), strings.ToLower(query))
}
