package domain

import (
	"context"
	"fmt"
	"gorm.io/gorm/schema"
	"reflect"
	"time"
)

// Business DATETIME columns carry Spring LocalDateTime wall-clock values.
// Technical expiration values and TIMESTAMP columns retain instant semantics.
type localDateTimeSerializer struct{}

func AsLocalDateTime(value time.Time) time.Time {
	return time.Date(value.Year(), value.Month(), value.Day(), value.Hour(), value.Minute(), value.Second(), value.Nanosecond(), time.UTC)
}

func LocalDateTimeSQL(value *time.Time) any {
	if value == nil {
		return nil
	}
	return value.Format("2006-01-02 15:04:05.999999999")
}
func LocalDateTimeJSON(value *time.Time) *string { return localDateTime(value) }

func init() { schema.RegisterSerializer("localDateTime", localDateTimeSerializer{}) }
func (localDateTimeSerializer) Value(_ context.Context, _ *schema.Field, _ reflect.Value, value any) (any, error) {
	if value == nil {
		return nil, nil
	}
	var wall time.Time
	switch v := value.(type) {
	case time.Time:
		wall = v
	case *time.Time:
		if v == nil {
			return nil, nil
		}
		wall = *v
	default:
		return nil, fmt.Errorf("invalid local datetime %T", value)
	}
	return wall.Format("2006-01-02 15:04:05.999999999"), nil
}
func (localDateTimeSerializer) Scan(ctx context.Context, field *schema.Field, dst reflect.Value, value any) error {
	if value == nil {
		return field.Set(ctx, dst, nil)
	}
	var text string
	switch v := value.(type) {
	case time.Time:
		text = v.Format("2006-01-02 15:04:05.999999999")
	case string:
		text = v
	case []byte:
		text = string(v)
	default:
		return fmt.Errorf("invalid stored local datetime %T", value)
	}
	wall, err := time.Parse("2006-01-02 15:04:05.999999999", text)
	if err != nil {
		return err
	}
	if field.FieldType.Kind() == reflect.Pointer {
		return field.Set(ctx, dst, &wall)
	}
	return field.Set(ctx, dst, wall)
}
func localDateTime(value *time.Time) *string {
	if value == nil {
		return nil
	}
	text := value.Format("2006-01-02T15:04:05.999999999")
	return &text
}
