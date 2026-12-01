package handler

import (
	"encoding/json"
	"errors"
	"final_assignment_backend_go/project/internal/reliability"
	"io"
	"log"
	"net/http"
	"strconv"
	"strings"
	"time"

	"github.com/gin-gonic/gin"

	"final_assignment_backend_go/project/internal/domain"
)

type DriverInformationController struct {
	driverService DriverInformationService
	userService   UserManagementService
}

// NewDriverInformationController 构造函数
func NewDriverInformationController(
	driverService DriverInformationService,
	userService UserManagementService,
) *DriverInformationController {
	return &DriverInformationController{
		driverService: driverService,
		userService:   userService,
	}
}

// RegisterRoutes 注册路由
func (c *DriverInformationController) RegisterRoutes(r *gin.Engine) {
	group := r.Group("/api/drivers")

	group.POST("", c.CreateDriver)
	group.GET("", c.GetAllDrivers)
	group.GET("/by-id-card", c.SearchByIdCardNumber)
	group.GET("/by-license-number", c.SearchByLicenseNumber)
	group.GET("/by-name", c.SearchByName)
	group.GET("/search/id-card", c.SearchByIdCardNumber)
	group.GET("/search/license", c.SearchByLicenseNumber)
	group.GET("/search/name", c.SearchByName)
	group.GET("/:driverId", c.GetDriverById)
	group.PUT("/:driverId", c.UpdateDriver)
	group.PUT("/:driverId/name", c.UpdateDriverName)
	group.PUT("/:driverId/contactNumber", c.UpdateDriverContactNumber)
	group.PUT("/:driverId/idCardNumber", c.UpdateDriverIdCardNumber)
	group.DELETE("/:driverId", c.DeleteDriver)
}

// CreateDriver 创建司机信息
func (c *DriverInformationController) CreateDriver(ctx *gin.Context) {
	if !RequireWrite(ctx, ResourceDrivers) {
		return
	}
	var driver domain.DriverInformation
	idempotencyKey := idempotencyKey(ctx)

	if err := ctx.ShouldBindJSON(&driver); err != nil {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid input"})
		return
	}

	if err := c.driverService.CheckAndInsertIdempotency(idempotencyKey, &driver, "create"); err != nil {
		if errors.Is(err, reliability.ErrReplay) || errors.Is(err, reliability.ErrConflict) || errors.Is(err, reliability.ErrInProgress) {
			ctx.JSON(http.StatusConflict, gin.H{"error": "duplicate request"})
			return
		}
		ctx.JSON(http.StatusInternalServerError, gin.H{"error": err.Error()})
		return
	}
	ctx.JSON(http.StatusCreated, apiOK(driver))
}

// GetDriverById 根据ID获取司机信息
func (c *DriverInformationController) GetDriverById(ctx *gin.Context) {
	id, err := strconv.Atoi(ctx.Param("driverId"))
	if err != nil {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid driver id"})
		return
	}

	driver, err := c.driverService.GetDriverById(id)
	if err != nil || !c.driverService.CanAccess(ctx.GetString("username"), Unscoped(ctx, ResourceDrivers), driver) {
		ctx.JSON(http.StatusNotFound, gin.H{"error": "driver not found"})
		return
	}
	ctx.JSON(http.StatusOK, driver)
}

// GetAllDrivers 获取所有司机信息
func (c *DriverInformationController) GetAllDrivers(ctx *gin.Context) {
	drivers, err := c.driverService.ListForRequester(ctx.GetString("username"), Unscoped(ctx, ResourceDrivers))
	if err != nil {
		ctx.JSON(http.StatusInternalServerError, gin.H{"error": err.Error()})
		return
	}
	ctx.JSON(http.StatusOK, drivers)
}

// UpdateDriver 更新司机完整信息
func (c *DriverInformationController) UpdateDriver(ctx *gin.Context) {
	if !RequireWrite(ctx, ResourceDrivers) {
		return
	}
	id, err := strconv.Atoi(ctx.Param("driverId"))
	if err != nil {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid driver id"})
		return
	}
	idempotencyKey := idempotencyKey(ctx)

	var updated domain.DriverInformation
	if err := ctx.ShouldBindJSON(&updated); err != nil {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid input"})
		return
	}

	updated.DriverID = id
	if err := c.driverService.CheckAndInsertIdempotency(idempotencyKey, &updated, "update"); err != nil {
		if errors.Is(err, reliability.ErrReplay) || errors.Is(err, reliability.ErrConflict) || errors.Is(err, reliability.ErrInProgress) {
			ctx.JSON(http.StatusConflict, gin.H{"error": "duplicate request"})
			return
		}
		ctx.JSON(http.StatusInternalServerError, gin.H{"error": err.Error()})
		return
	}

	c.updateUserModifiedTime(id)
	ctx.JSON(http.StatusOK, apiOK(updated))
}

func readDriverField(ctx *gin.Context, keys ...string) (string, error) {
	raw, err := io.ReadAll(ctx.Request.Body)
	if err != nil {
		return "", err
	}
	text := strings.TrimSpace(string(raw))
	if text == "" {
		return "", io.EOF
	}
	if strings.HasPrefix(text, "\"") {
		var value string
		if err := json.Unmarshal(raw, &value); err != nil {
			return "", err
		}
		value = strings.TrimSpace(value)
		if value == "" {
			return "", io.EOF
		}
		return value, nil
	}
	var object map[string]string
	if err := json.Unmarshal(raw, &object); err != nil {
		return "", err
	}
	for _, key := range keys {
		if value := strings.TrimSpace(object[key]); value != "" {
			return value, nil
		}
	}
	return "", io.EOF
}

// UpdateDriverName 更新司机姓名
func (c *DriverInformationController) UpdateDriverName(ctx *gin.Context) {
	if !RequireWrite(ctx, ResourceDrivers) {
		return
	}
	id, err := strconv.Atoi(ctx.Param("driverId"))
	if err != nil {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid driver id"})
		return
	}
	idempotencyKey := idempotencyKey(ctx)

	name, err := readDriverField(ctx, "name")
	if err != nil {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid input"})
		return
	}

	driver, err := c.driverService.GetDriverById(id)
	if err != nil {
		ctx.JSON(http.StatusNotFound, gin.H{"error": "driver not found"})
		return
	}
	driver.Name = name

	if err := c.driverService.CheckAndInsertIdempotency(idempotencyKey, driver, "update"); err != nil {
		if errors.Is(err, reliability.ErrReplay) || errors.Is(err, reliability.ErrConflict) || errors.Is(err, reliability.ErrInProgress) {
			ctx.JSON(http.StatusConflict, gin.H{"error": "duplicate request"})
			return
		}
		ctx.JSON(http.StatusInternalServerError, gin.H{"error": err.Error()})
		return
	}

	c.updateUserModifiedTime(id)
	ctx.Status(http.StatusNoContent)
}

// UpdateDriverContactNumber 更新司机联系电话
func (c *DriverInformationController) UpdateDriverContactNumber(ctx *gin.Context) {
	if !RequireWrite(ctx, ResourceDrivers) {
		return
	}
	id, err := strconv.Atoi(ctx.Param("driverId"))
	if err != nil {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid driver id"})
		return
	}
	idempotencyKey := idempotencyKey(ctx)

	contactNumber, err := readDriverField(ctx, "contactNumber", "phoneNumber")
	if err != nil {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid input"})
		return
	}

	driver, err := c.driverService.GetDriverById(id)
	if err != nil {
		ctx.JSON(http.StatusNotFound, gin.H{"error": "driver not found"})
		return
	}
	driver.ContactNumber = contactNumber

	if err := c.driverService.CheckAndInsertIdempotency(idempotencyKey, driver, "update"); err != nil {
		if errors.Is(err, reliability.ErrReplay) || errors.Is(err, reliability.ErrConflict) || errors.Is(err, reliability.ErrInProgress) {
			ctx.JSON(http.StatusConflict, gin.H{"error": "duplicate request"})
			return
		}
		ctx.JSON(http.StatusInternalServerError, gin.H{"error": err.Error()})
		return
	}

	c.updateUserModifiedTime(id)
	ctx.Status(http.StatusNoContent)
}

// UpdateDriverIdCardNumber 更新司机身份证号码
func (c *DriverInformationController) UpdateDriverIdCardNumber(ctx *gin.Context) {
	if !RequireWrite(ctx, ResourceDrivers) {
		return
	}
	id, err := strconv.Atoi(ctx.Param("driverId"))
	if err != nil {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid driver id"})
		return
	}
	idempotencyKey := idempotencyKey(ctx)

	idCardNumber, err := readDriverField(ctx, "idCardNumber")
	if err != nil {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid input"})
		return
	}

	driver, err := c.driverService.GetDriverById(id)
	if err != nil {
		ctx.JSON(http.StatusNotFound, gin.H{"error": "driver not found"})
		return
	}
	driver.IDCardNumber = idCardNumber

	if err := c.driverService.CheckAndInsertIdempotency(idempotencyKey, driver, "update"); err != nil {
		if errors.Is(err, reliability.ErrReplay) || errors.Is(err, reliability.ErrConflict) || errors.Is(err, reliability.ErrInProgress) {
			ctx.JSON(http.StatusConflict, gin.H{"error": "duplicate request"})
			return
		}
		ctx.JSON(http.StatusInternalServerError, gin.H{"error": err.Error()})
		return
	}

	c.updateUserModifiedTime(id)
	ctx.Status(http.StatusNoContent)
}

// DeleteDriver 删除司机信息
func (c *DriverInformationController) DeleteDriver(ctx *gin.Context) {
	if !RequireWrite(ctx, ResourceDrivers) {
		return
	}
	id, err := strconv.Atoi(ctx.Param("driverId"))
	if err != nil {
		ctx.JSON(http.StatusBadRequest, gin.H{"error": "invalid driver id"})
		return
	}

	if err := c.driverService.DeleteDriver(id); err != nil {
		ctx.JSON(http.StatusNotFound, gin.H{"error": "driver not found"})
		return
	}
	ctx.Status(http.StatusNoContent)
}

// SearchByIdCardNumber 按身份证号搜索
func (c *DriverInformationController) SearchByIdCardNumber(ctx *gin.Context) {
	if !RequireUnscoped(ctx, ResourceDrivers) {
		return
	}
	query := searchQuery(ctx)
	page, _ := strconv.Atoi(ctx.DefaultQuery("page", "1"))
	size, _ := strconv.Atoi(ctx.DefaultQuery("size", "10"))

	results, err := c.driverService.SearchByIdCardNumber(query, page, size)
	if err != nil {
		ctx.JSON(http.StatusInternalServerError, gin.H{"error": err.Error()})
		return
	}
	if len(results) == 0 {
		ctx.Status(http.StatusNoContent)
		return
	}
	ctx.JSON(http.StatusOK, results)
}

// SearchByLicenseNumber 按驾驶证号搜索
func (c *DriverInformationController) SearchByLicenseNumber(ctx *gin.Context) {
	query := searchQuery(ctx)
	page, _ := strconv.Atoi(ctx.DefaultQuery("page", "1"))
	size, _ := strconv.Atoi(ctx.DefaultQuery("size", "10"))

	results, err := c.driverService.SearchByLicenseNumber(query, page, size)
	if err != nil {
		ctx.JSON(http.StatusInternalServerError, gin.H{"error": err.Error()})
		return
	}
	ctx.JSON(http.StatusOK, c.driverService.FilterForRequester(ctx.GetString("username"), Unscoped(ctx, ResourceDrivers), results))
}

// SearchByName 按姓名搜索
func (c *DriverInformationController) SearchByName(ctx *gin.Context) {
	query := searchQuery(ctx)
	page, _ := strconv.Atoi(ctx.DefaultQuery("page", "1"))
	size, _ := strconv.Atoi(ctx.DefaultQuery("size", "10"))

	results, err := c.driverService.SearchByName(query, page, size)
	if err != nil {
		ctx.JSON(http.StatusInternalServerError, gin.H{"error": err.Error()})
		return
	}
	ctx.JSON(http.StatusOK, c.driverService.FilterForRequester(ctx.GetString("username"), Unscoped(ctx, ResourceDrivers), results))
}

// 更新用户管理修改时间
func (c *DriverInformationController) updateUserModifiedTime(driverId int) {
	user, err := c.userService.GetUserById(driverId)
	if err != nil {
		log.Printf("No UserManagement found for driverId %d", driverId)
		return
	}
	user.ModifiedTime = serviceTimePtr(time.Now())
	c.userService.UpdateUser(user)
}

func serviceTimePtr(t time.Time) *time.Time {
	return &t
}

func searchQuery(ctx *gin.Context) string {
	if keywords := strings.TrimSpace(ctx.Query("keywords")); keywords != "" {
		return keywords
	}
	return strings.TrimSpace(ctx.Query("query"))
}
