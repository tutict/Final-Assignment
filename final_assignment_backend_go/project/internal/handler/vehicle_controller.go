package handler

import (
	"errors"
	"final_assignment_backend_go/project/internal/reliability"
	"log"
	"net/http"
	"net/url"
	"strconv"
	"strings"

	"github.com/gin-gonic/gin"

	"final_assignment_backend_go/project/internal/domain"
)

type VehicleController struct {
	vehicleService VehicleService
}

func NewVehicleController(vehicleService VehicleService) *VehicleController {
	return &VehicleController{vehicleService: vehicleService}
}

// 注册路由
func (vc *VehicleController) RegisterRoutes(r *gin.Engine) {
	v := r.Group("/api/vehicles")
	{
		v.GET("/search", vc.SearchVehicles)
		v.GET("/search/license", vc.SearchByLicense)
		v.GET("/search/license/global", vc.SearchLicenseGlobal)
		v.GET("/search/owner", vc.SearchByOwnerIdCard)
		v.GET("/search/owner/name", vc.SearchByOwnerNameQuery)
		v.GET("/search/type", vc.SearchByTypeQuery)
		v.GET("/search/status", vc.SearchByStatusQuery)
		v.GET("/search/general", vc.SearchGeneral)
		v.GET("/autocomplete/license-plate/me", vc.GetLicensePlateAutocomplete)
		v.GET("/autocomplete/vehicle-type/me", vc.GetVehicleTypeAutocomplete)
		v.GET("/autocomplete/license-plate-globally/me", vc.GetLicensePlateAutocompleteGlobally)
		v.GET("/autocomplete/vehicle-type-globally/me", vc.GetVehicleTypeAutocompleteGlobally)
		v.POST("", vc.CreateVehicle)
		v.GET("/license-plate/:licensePlate", vc.GetVehicleByLicensePlate)
		v.GET("", vc.GetAllVehicles)
		v.GET("/type/:vehicleType", vc.GetByType)
		v.GET("/owner/:ownerName", vc.GetByOwnerName)
		v.GET("/id-card-number/:idCardNumber", vc.GetByIdCardNumber)
		v.GET("/status/:status", vc.GetByStatus)
		v.GET("/drivers/:driverId/records", vc.GetByDriverId)
		v.DELETE("/license-plate/:licensePlate", vc.DeleteByLicensePlate)
		v.GET("/exists/:licensePlate", vc.IsLicensePlateExists)
		v.GET("/:vehicleId", vc.GetVehicleById)
		v.PUT("/:vehicleId", vc.UpdateVehicle)
		v.DELETE("/:vehicleId", vc.DeleteById)
	}
}

// --- Handler 实现 ---

func (vc *VehicleController) SearchByLicense(c *gin.Context) {
	lp := strings.TrimSpace(c.Query("licensePlate"))
	if lp == "" {
		lp = strings.TrimSpace(c.Query("keywords"))
	}
	if lp == "" {
		c.JSON(http.StatusBadRequest, gin.H{"error": "licensePlate is required"})
		return
	}
	vehicle, err := vc.vehicleService.GetByLicensePlate(lp)
	if err != nil || vehicle == nil || !vc.vehicleService.CanAccess(c.GetString("username"), Unscoped(c, ResourceVehicles), vehicle, requesterAccountIDs(c)...) {
		c.JSON(http.StatusNotFound, gin.H{"error": "vehicle not found"})
		return
	}
	c.JSON(http.StatusOK, vehicle)
}

func (vc *VehicleController) SearchLicenseGlobal(c *gin.Context) {
	prefix := c.Query("prefix")
	c.JSON(http.StatusOK, vc.vehicleService.GetLicensePlateGlobally(prefix))
}

func (vc *VehicleController) SearchByOwnerIdCard(c *gin.Context) {
	list := vc.vehicleService.GetByIdCardNumber(c.Query("idCard"))
	c.JSON(http.StatusOK, vc.scopedVehicles(c, list))
}

func (vc *VehicleController) SearchByOwnerNameQuery(c *gin.Context) {
	list := vc.vehicleService.GetByOwnerName(c.Query("ownerName"))
	c.JSON(http.StatusOK, vc.scopedVehicles(c, list))
}

func (vc *VehicleController) SearchByTypeQuery(c *gin.Context) {
	list := vc.vehicleService.GetByType(c.Query("type"))
	c.JSON(http.StatusOK, vc.scopedVehicles(c, list))
}

func (vc *VehicleController) SearchByStatusQuery(c *gin.Context) {
	list := vc.vehicleService.GetByStatus(c.Query("status"))
	c.JSON(http.StatusOK, vc.scopedVehicles(c, list))
}

func (vc *VehicleController) SearchGeneral(c *gin.Context) {
	query := strings.TrimSpace(c.Query("keywords"))
	if query == "" {
		query = strings.TrimSpace(c.Query("query"))
	}
	page, _ := strconv.Atoi(c.DefaultQuery("page", "1"))
	size, _ := strconv.Atoi(c.DefaultQuery("size", "20"))
	results, err := vc.vehicleService.SearchVehicles(query, page, size)
	if err != nil {
		c.JSON(http.StatusInternalServerError, gin.H{"error": err.Error()})
		return
	}
	c.JSON(http.StatusOK, vc.scopedVehicles(c, results))
}

func (vc *VehicleController) scopedVehicles(c *gin.Context, list []domain.VehicleInformation) []domain.VehicleInformation {
	return vc.vehicleService.FilterForRequester(c.GetString("username"), Unscoped(c, ResourceVehicles), list, requesterAccountIDs(c)...)
}

func (vc *VehicleController) SearchVehicles(c *gin.Context) {
	query := c.Query("query")
	page, _ := strconv.Atoi(c.DefaultQuery("page", "1"))
	size, _ := strconv.Atoi(c.DefaultQuery("size", "10"))

	vehicles, err := vc.vehicleService.SearchVehicles(query, page, size)
	if err != nil {
		c.JSON(http.StatusBadRequest, gin.H{"error": err.Error()})
		return
	}
	c.JSON(http.StatusOK, vc.vehicleService.FilterForRequester(c.GetString("username"), Unscoped(c, ResourceVehicles), vehicles, requesterAccountIDs(c)...))
}

func (vc *VehicleController) GetLicensePlateAutocomplete(c *gin.Context) {
	prefix := c.Query("prefix")
	idCard := c.Query("idCardNumber")
	maxSuggestions, _ := strconv.Atoi(c.DefaultQuery("maxSuggestions", "5"))

	prefix, _ = url.QueryUnescape(prefix)
	idCard, _ = url.QueryUnescape(idCard)

	suggestions := vc.vehicleService.GetLicensePlateAutocomplete(idCard, prefix, maxSuggestions)
	c.JSON(http.StatusOK, suggestions)
}

func (vc *VehicleController) GetVehicleTypeAutocomplete(c *gin.Context) {
	prefix := c.Query("prefix")
	idCard := c.Query("idCardNumber")
	maxSuggestions, _ := strconv.Atoi(c.DefaultQuery("maxSuggestions", "5"))

	prefix, _ = url.QueryUnescape(prefix)
	idCard, _ = url.QueryUnescape(idCard)

	suggestions := vc.vehicleService.GetVehicleTypeAutocomplete(idCard, prefix, maxSuggestions)
	c.JSON(http.StatusOK, suggestions)
}

func (vc *VehicleController) GetLicensePlateAutocompleteGlobally(c *gin.Context) {
	if !RequireUnscoped(c, ResourceVehicles) {
		return
	}
	prefix := c.Query("licensePlate")
	prefix, _ = url.QueryUnescape(prefix)

	suggestions := vc.vehicleService.GetLicensePlateGlobally(prefix)
	c.JSON(http.StatusOK, suggestions)
}

func (vc *VehicleController) GetVehicleTypeAutocompleteGlobally(c *gin.Context) {
	if !RequireUnscoped(c, ResourceVehicles) {
		return
	}
	prefix := c.Query("vehicleType")
	prefix, _ = url.QueryUnescape(prefix)

	suggestions := vc.vehicleService.GetVehicleTypeGlobally(prefix)
	c.JSON(http.StatusOK, suggestions)
}

func (vc *VehicleController) CreateVehicle(c *gin.Context) {
	if !RequireWrite(c, ResourceVehicles) {
		return
	}
	var vehicle domain.VehicleInformation
	idempotencyKey := idempotencyKey(c)

	if err := c.ShouldBindJSON(&vehicle); err != nil {
		c.JSON(http.StatusBadRequest, gin.H{"error": err.Error()})
		return
	}
	if err := vc.vehicleService.CreateVehicle(idempotencyKey, &vehicle); err != nil {
		if errors.Is(err, reliability.ErrReplay) || errors.Is(err, reliability.ErrConflict) || errors.Is(err, reliability.ErrInProgress) {
			c.Status(http.StatusConflict)
		} else {
			c.JSON(http.StatusInternalServerError, gin.H{"error": err.Error()})
		}
		return
	}
	c.JSON(http.StatusCreated, apiOK(vehicle))
}

func (vc *VehicleController) GetVehicleById(c *gin.Context) {
	id, _ := strconv.Atoi(c.Param("vehicleId"))
	vehicle, err := vc.vehicleService.GetById(id)
	if err != nil || !vc.vehicleService.CanAccess(c.GetString("username"), Unscoped(c, ResourceVehicles), vehicle, requesterAccountIDs(c)...) {
		c.JSON(http.StatusNotFound, gin.H{"error": "vehicle not found"})
		return
	}
	c.JSON(http.StatusOK, vehicle)
}

func (vc *VehicleController) GetVehicleByLicensePlate(c *gin.Context) {
	lp := c.Param("licensePlate")
	vehicle, err := vc.vehicleService.GetByLicensePlate(lp)
	if err != nil || !vc.vehicleService.CanAccess(c.GetString("username"), Unscoped(c, ResourceVehicles), vehicle, requesterAccountIDs(c)...) {
		c.JSON(http.StatusNotFound, gin.H{"error": "vehicle not found"})
		return
	}
	c.JSON(http.StatusOK, vehicle)
}

func (vc *VehicleController) GetAllVehicles(c *gin.Context) {
	c.JSON(http.StatusOK, vc.vehicleService.ListForRequester(c.GetString("username"), Unscoped(c, ResourceVehicles), requesterAccountIDs(c)...))
}

func (vc *VehicleController) GetByType(c *gin.Context) {
	typ := c.Param("vehicleType")
	list := vc.vehicleService.GetByType(typ)
	c.JSON(http.StatusOK, vc.vehicleService.FilterForRequester(c.GetString("username"), Unscoped(c, ResourceVehicles), list, requesterAccountIDs(c)...))
}

func (vc *VehicleController) GetByOwnerName(c *gin.Context) {
	name := c.Param("ownerName")
	list := vc.vehicleService.GetByOwnerName(name)
	c.JSON(http.StatusOK, vc.vehicleService.FilterForRequester(c.GetString("username"), Unscoped(c, ResourceVehicles), list, requesterAccountIDs(c)...))
}

func (vc *VehicleController) GetByDriverId(c *gin.Context) {
	driverID, err := strconv.Atoi(c.Param("driverId"))
	if err != nil || driverID <= 0 {
		c.JSON(http.StatusBadRequest, gin.H{"error": "driverId must be a positive integer"})
		return
	}
	if !Unscoped(c, ResourceVehicles) {
		c.JSON(http.StatusOK, vc.vehicleService.ListForRequester(c.GetString("username"), false, requesterAccountIDs(c)...))
		return
	}
	c.JSON(http.StatusOK, vc.vehicleService.GetByDriverId(driverID))
}

func (vc *VehicleController) GetByIdCardNumber(c *gin.Context) {
	if !RequireUnscoped(c, ResourceVehicles) {
		return
	}
	idCard := c.Param("idCardNumber")
	list := vc.vehicleService.GetByIdCardNumber(idCard)
	c.JSON(http.StatusOK, list)
}

func (vc *VehicleController) GetByStatus(c *gin.Context) {
	status := c.Param("status")
	list := vc.vehicleService.GetByStatus(status)
	c.JSON(http.StatusOK, vc.vehicleService.FilterForRequester(c.GetString("username"), Unscoped(c, ResourceVehicles), list, requesterAccountIDs(c)...))
}

func (vc *VehicleController) UpdateVehicle(c *gin.Context) {
	if !RequireWrite(c, ResourceVehicles) {
		return
	}
	var vehicle domain.VehicleInformation
	idempotencyKey := idempotencyKey(c)
	id, _ := strconv.Atoi(c.Param("vehicleId"))

	if err := c.ShouldBindJSON(&vehicle); err != nil {
		c.JSON(http.StatusBadRequest, gin.H{"error": err.Error()})
		return
	}
	vehicle.VehicleID = id
	if err := vc.vehicleService.UpdateVehicle(idempotencyKey, &vehicle); err != nil {
		if errors.Is(err, reliability.ErrReplay) || errors.Is(err, reliability.ErrConflict) || errors.Is(err, reliability.ErrInProgress) {
			c.Status(http.StatusConflict)
		} else {
			c.JSON(http.StatusInternalServerError, gin.H{"error": err.Error()})
		}
		return
	}
	c.JSON(http.StatusOK, vehicle)
}

func (vc *VehicleController) DeleteById(c *gin.Context) {
	if !RequireWrite(c, ResourceVehicles) {
		return
	}
	id, _ := strconv.Atoi(c.Param("vehicleId"))
	if err := vc.vehicleService.DeleteById(id); err != nil {
		c.JSON(http.StatusInternalServerError, gin.H{"error": err.Error()})
		return
	}
	c.Status(http.StatusNoContent)
}

func (vc *VehicleController) DeleteByLicensePlate(c *gin.Context) {
	if !RequireWrite(c, ResourceVehicles) {
		return
	}
	lp := c.Param("licensePlate")
	if err := vc.vehicleService.DeleteByLicensePlate(lp); err != nil {
		log.Println("Failed to delete:", err)
		c.JSON(http.StatusInternalServerError, gin.H{"error": err.Error()})
		return
	}
	c.Status(http.StatusNoContent)
}

func (vc *VehicleController) IsLicensePlateExists(c *gin.Context) {
	lp := c.Param("licensePlate")
	exists := vc.vehicleService.IsLicensePlateExists(lp)
	c.JSON(http.StatusOK, gin.H{"exists": exists})
}
