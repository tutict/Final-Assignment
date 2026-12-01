package reliability

import (
	"fmt"
	"gorm.io/gorm"
	"sync"
	"testing"
	"time"
)

func TestFailedLedgerRetryHasOnlyOneWinner(t *testing.T) {
	db := openTraffic(t)
	key := fmt.Sprintf("retry-%d", time.Now().UnixNano())
	fp := Fingerprint("same mutation")
	row := RequestHistory{IdempotencyKey: key, RequestMethod: "POST", RequestURL: "/api/payments", BusinessType: "PAYMENT_CREATE", RequestParams: fp, BusinessStatus: "FAILED", Generation: 1, CreatedAt: time.Now(), UpdatedAt: time.Now()}
	if err := db.Create(&row).Error; err != nil {
		t.Fatal(err)
	}
	arrived := make(chan struct{}, 2)
	release := make(chan struct{})
	if err := db.Callback().Query().After("gorm:query").Register("test:parallel_failed_reads", func(tx *gorm.DB) {
		if snapshot, ok := tx.Statement.Dest.(*RequestHistory); ok && snapshot.IdempotencyKey == key && snapshot.BusinessStatus == "FAILED" {
			arrived <- struct{}{}
			<-release
		}
	}); err != nil {
		t.Fatal(err)
	}
	errs := make([]error, 2)
	var wg sync.WaitGroup
	for i := range errs {
		wg.Add(1)
		go func(i int) {
			defer wg.Done()
			_, errs[i] = Acquire(db, key, "PAYMENT_CREATE", "POST", "/api/payments", fp, nil)
		}(i)
	}
	<-arrived
	<-arrived
	close(release)
	wg.Wait()
	winners := 0
	for _, err := range errs {
		if err == nil {
			winners++
		}
	}
	if winners != 1 {
		t.Fatalf("failed retry winners=%d errors=%v", winners, errs)
	}
}
