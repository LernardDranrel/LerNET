package expert

import (
	"context"
	"errors"
	"testing"
	"testing/synctest"
	"time"
)

// A flow may own the very last generation reference, and have already started
// its real close on another goroutine when the stop button is pressed.
func TestLerNETCloseObservesFinishingRetirement(t *testing.T) {
	for _, outcome := range []string{"proof", "provider failure", "sticky ingress", "blocked"} {
		t.Run(outcome, func(t *testing.T) {
			synctest.Test(t, func(t *testing.T) {
				ctx, cancel := context.WithCancel(context.Background())
				release := make(chan struct{})
				mux := &switchRouter{}
				calls := 0
				g := &generation{close: func() error {
					calls++
					<-release
					if outcome == "provider failure" {
						return ErrExitCleanup
					}
					return nil
				}}
				if err := mux.publish(ctx, g); err != nil {
					t.Fatal(err)
				}
				go func() { _ = mux.disposeGeneration(g) }()
				synctest.Wait()
				// Ingress has already closed. No TUN, actual provider or host service is used.
				s := &Session{ctx: ctx, cancel: cancel, mux: mux, ingressCloseFinished: true}
				ingressFailure := errors.New("ingress close failed")
				if outcome == "sticky ingress" {
					s.ingressCloseErr = ingressFailure
				}
				if outcome != "blocked" {
					go func() { time.Sleep(23 * time.Millisecond); close(release) }()
				}
				begin := time.Now()
				err := s.Close()
				took := time.Since(begin)
				switch outcome {
				case "proof":
					if err != nil || !s.closeConfirmed || took < 23*time.Millisecond {
						t.Errorf("did not await actual drain proof: %v after %v", err, took)
					}
				case "provider failure":
					if !errors.Is(err, ErrExitCleanup) || s.closeConfirmed {
						t.Errorf("late failure not observed: %v after %v", err, took)
					}
				case "sticky ingress":
					if !errors.Is(err, ingressFailure) || s.closeConfirmed || took != 0 {
						t.Errorf("sticky failure should return immediately, got %v after %v", err, took)
					}
				case "blocked":
					if !errors.Is(err, ErrClosePending) || s.closeConfirmed || took < 50*time.Millisecond || took > time.Second {
						t.Errorf("unbounded wait or unproved closure: %v after %v", err, took)
					}
					close(release)
				}
				time.Sleep(50 * time.Millisecond)
				synctest.Wait()
				if calls != 1 {
					t.Fatalf("repeated provider close: %d", calls)
				}
				retry := s.Close()
				if (retry == nil) != (outcome == "proof" || outcome == "blocked") {
					t.Fatalf("lost late outcome, retry %v", retry)
				}
			})
		})
	}
}
