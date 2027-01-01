package domain

import (
	"context"
	"fmt"
	"gorm.io/gorm/schema"
	"reflect"
	"time"
)

// Calendar dates are written as SQL date strings. The MySQL connection's
// timezone must not turn a wall-calendar value into the previous day.
type calendarSerializer struct{}

func init() { schema.RegisterSerializer("calendarDate", calendarSerializer{}) }
func (calendarSerializer) Value(_ context.Context, _ *schema.Field, _ reflect.Value, value any) (any, error) {
	if value == nil {
		return nil, nil
	}
	date, ok := value.(*time.Time)
	if !ok {
		return nil, fmt.Errorf("invalid calendar field %T", value)
	}
	if date == nil {
		return nil, nil
	}
	return date.Format("2006-01-02"), nil
}
func (calendarSerializer) Scan(ctx context.Context, field *schema.Field, dst reflect.Value, value any) error {
	if value == nil {
		return field.Set(ctx, dst, nil)
	}
	var text string
	switch date := value.(type) {
	case time.Time:
		text = date.Format("2006-01-02")
	case string:
		text = date
	case []byte:
		text = string(date)
	default:
		return fmt.Errorf("invalid stored calendar field %T", value)
	}
	date, err := time.Parse("2006-01-02", text)
	if err != nil {
		return err
	}
	return field.Set(ctx, dst, &date)
}
