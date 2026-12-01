package reliability

import (
	"fmt"
	"testing"
	"time"
)

func TestLoginBucketsRecoverCapacityWithoutDroppingActiveLocks(t *testing.T) {
	now := time.Now()
	buckets := map[string]*loginBucket{}
	for i := 0; i < 4096; i++ {
		buckets[fmt.Sprint(i)] = &loginBucket{stamps: []time.Time{now.Add(-2 * time.Minute)}}
	}
	buckets["0"] = &loginBucket{lockedUntil: now.Add(time.Minute)}
	pruneLoginBuckets(buckets, now)
	if len(buckets) != 1 {
		t.Fatalf("expired buckets retained=%d", len(buckets))
	}
	if reserveLogin(buckets, "0", 8, now) == 0 {
		t.Fatal("active lock was removed")
	}
	for i := 1; i < 4096; i++ {
		if retry := reserveLogin(buckets, fmt.Sprint(i), 8, now); retry != 0 {
			t.Fatal("capacity recovered too early")
		}
	}
	if retry := reserveLogin(buckets, "overflow", 8, now); retry == 0 || len(buckets) != 4096 {
		t.Fatalf("overflow retry=%d size=%d", retry, len(buckets))
	}
}
