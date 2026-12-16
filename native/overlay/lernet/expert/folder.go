package expert

import (
	"context"
	"errors"
	"math/rand"
	"net"
	"sort"
	"sync"
	"time"

	"github.com/sagernet/sing-box/adapter"
	M "github.com/sagernet/sing/common/metadata"
)

type candidateHealth struct {
	latency             int64
	checked             time.Time
	failedUntil         time.Time
	transportGeneration int64
	gate                *exitGate
	recent              []healthObservation
	okCount, failCount  int
}

type healthObservation struct {
	at time.Time
	ok bool
}

const (
	stableWindow     = 30 * time.Minute
	maxStableSamples = 4096
)

func (h *candidateHealth) dropOldest() {
	if h.recent[0].ok {
		h.okCount--
	} else {
		h.failCount--
	}
	h.recent = h.recent[1:]
}

func (h *candidateHealth) prune(now time.Time) {
	for len(h.recent) > 0 && now.Sub(h.recent[0].at) > stableWindow {
		h.dropOldest()
	}
}

// History is distinct from readiness: a single missed check affects rank,
// but only the configured failure threshold can retire a working exit.
func (h *candidateHealth) observe(now time.Time, ok bool) {
	h.prune(now)
	if len(h.recent) >= maxStableSamples {
		h.dropOldest()
	}
	h.recent = append(h.recent, healthObservation{at: now, ok: ok})
	if ok {
		h.okCount++
	} else {
		h.failCount++
	}
}

type folderSelection struct {
	cancel context.CancelFunc
	done   chan struct{}
	tag    string
	err    error
}
type folderGate struct {
	ctx            context.Context
	registry       *gateRegistry
	options        FolderOptions
	mu             sync.Mutex
	selected       string
	health         map[string]candidateHealth
	pending        int
	selection      *folderSelection
	healthChecking bool
	healthDone     chan struct{}
	healthCancel   context.CancelFunc
	failures       int
	direct         adapter.Outbound
	networkEpoch   int64
	nextHealth     time.Time
	// Backup checks: one candidate at a time, in rotation, at a random 45 s - 5 min pace.
	nextBackup     time.Time
	backupCursor   int
	backupChecking bool
	backupCancel   context.CancelFunc
	// "fast" strategy: when a healthy exit was last left for a faster one.
	lastFastSwitch time.Time
}

func (f *folderGate) Type() string      { return "selector" }
func (f *folderGate) Tag() string       { return f.options.Tag }
func (f *folderGate) Network() []string { return []string{"tcp", "udp"} }
func (f *folderGate) Dependencies() []string {
	return append([]string(nil), f.options.CandidateTags...)
}

func (f *folderGate) currentReadyLocked() bool {
	sample := f.health[f.selected]
	return f.selected != "" && sample.latency > 0 && sample.gate != nil &&
		time.Since(sample.checked) <= time.Duration(f.options.HealthTTLms)*time.Millisecond &&
		!time.Now().Before(sample.failedUntil) && sample.gate.matchesGeneration(sample.transportGeneration)
}

func (f *folderGate) choose(ctx context.Context) (*exitGate, error) {
	f.mu.Lock()
	if f.pending >= f.options.MaxPendingFlows {
		f.mu.Unlock()
		return nil, ErrBusy
	}
	f.pending++
	defer func() { f.mu.Lock(); f.pending--; f.mu.Unlock() }()
	if f.currentReadyLocked() {
		tag := f.selected
		f.mu.Unlock()
		return f.registry.gate(tag)
	}
	epoch := f.networkEpoch
	w := f.selection
	if w == nil {
		w = &folderSelection{done: make(chan struct{})}
		f.selection = w
		// All callers share a native selection operation, but each keeps its own
		// first-flow deadline. Selection itself has the same bounded global budget.
		selectionCtx, cancel := context.WithTimeout(f.ctx, time.Duration(f.options.FirstFlowTimeoutMs)*time.Millisecond)
		w.cancel = cancel
		go func() {
			defer cancel()
			tag, err := f.selectCandidate(selectionCtx)
			f.mu.Lock()
			if epoch != f.networkEpoch {
				err = errors.New("network_changed_during_selection")
			}
			w.tag, w.err = tag, err
			if err == nil {
				f.selected = tag
				f.failures = 0
			}
			if f.selection == w {
				f.selection = nil
			}
			close(w.done)
			f.mu.Unlock()
			code := "ok"
			if err != nil {
				code = "failed"
				if err.Error() == "network_changed_during_selection" {
					code = "network_changed_during_selection"
				}
			}
			emitDiag("folder_select", "edge", "outcome="+code, "state="+diagToken(tag))
		}()
	}
	f.mu.Unlock()
	select {
	case <-ctx.Done():
		return nil, ctx.Err()
	case <-w.done:
	}
	if w.err != nil {
		return nil, w.err
	}
	f.mu.Lock()
	current := epoch == f.networkEpoch
	f.mu.Unlock()
	if !current {
		return nil, errors.New("network_changed_during_selection")
	}
	return f.registry.gate(w.tag)
}

const candidateSlots = 2

// candidateGap is a variable so tests can make it zero.
var candidateGap = func() time.Duration {
	return time.Duration(150+rand.Intn(251)) * time.Millisecond
}

func (f *folderGate) selectCandidate(ctx context.Context) (string, error) {
	f.mu.Lock()
	previous := f.selected
	epoch := f.networkEpoch
	if health := f.healthDone; health != nil {
		// Once proof has expired, reuse the active check instead of manufacturing
		// a second simultaneous failure for the very same request.
		f.mu.Unlock()
		select {
		case <-ctx.Done():
			return "", ctx.Err()
		case <-health:
		}
		f.mu.Lock()
		if epoch != f.networkEpoch {
			f.mu.Unlock()
			return "", errors.New("network_changed_during_selection")
		}
		if f.currentReadyLocked() {
			tag := f.selected
			f.mu.Unlock()
			return tag, nil
		}
		previous = f.selected
	}
	tags := append([]string(nil), f.options.CandidateTags...)
	stable := f.options.Strategy == "stable"
	if !f.options.AutoSwap {
		if previous != "" {
			tags = []string{previous}
		} else if !stable && f.options.PreferredTag != "" && f.options.Selection == "preferred" {
			tags = []string{f.options.PreferredTag}
		}
	}
	preferred := f.options.PreferredTag
	if previous != "" {
		preferred = previous
	}
	var priority map[string]int
	if stable {
		now := time.Now()
		scores := make(map[string]float64, len(tags))
		for _, tag := range tags {
			h := f.health[tag]
			h.prune(now)
			f.health[tag] = h
			if now.Before(h.failedUntil) {
				scores[tag] = -1
			} else {
				scores[tag] = float64(h.okCount+1) / float64(h.okCount+h.failCount+2)
			}
		}
		sort.SliceStable(tags, func(i, j int) bool { return scores[tags[i]] > scores[tags[j]] })
		// Expired proof and a network change both call for a recheck, not a switch.
		if len(tags) > 0 && (previous == "" || !f.health[previous].failedUntil.IsZero()) {
			preferred = tags[0]
		}
		priority = make(map[string]int, len(tags))
		for index, tag := range tags {
			priority[tag] = index
		}
	}
	f.mu.Unlock()
	sort.SliceStable(tags, func(i, j int) bool { return tags[i] == preferred && tags[j] != preferred })
	ctx, cancel := context.WithCancel(ctx)
	defer cancel()
	type candidateResult struct {
		tag     string
		latency *int64
	}
	results := make(chan candidateResult, len(tags))
	// Anti-DPI: no burst of parallel handshakes to every server of the folder. At most two
	// candidates are in flight, started in order (preferred first) with a random 150–400 ms gap.
	slots := make(chan struct{}, candidateSlots)
	probe := func(tag string) {
		defer func() { <-slots }()
		f.mu.Lock()
		sample := f.health[tag]
		validEpoch := f.networkEpoch == epoch
		f.mu.Unlock()
		if ctx.Err() != nil || !validEpoch || time.Now().Before(sample.failedUntil) {
			results <- candidateResult{tag: tag}
			return
		}
		gate, err := f.registry.gate(tag)
		if err != nil {
			results <- candidateResult{tag: tag}
			return
		}
		if err = gate.wake(ctx); err != nil {
			if ctx.Err() == nil && !errors.Is(err, ErrBusy) && !errors.Is(err, context.Canceled) {
				f.failedEpoch(tag, epoch)
			}
			results <- candidateResult{tag: tag}
			return
		}
		result := f.probeCandidate(ctx, gate, epoch)
		if result.HTTPSLatencyMs == nil {
			results <- candidateResult{tag: tag}
			return
		}
		f.mu.Lock()
		valid := f.recordCandidateLocked(gate, result, epoch)
		f.mu.Unlock()
		if !valid {
			results <- candidateResult{tag: tag}
			return
		}
		results <- candidateResult{tag: tag, latency: result.HTTPSLatencyMs}
	}
	go func() {
		for i, tag := range tags {
			if i > 0 {
				gap := time.NewTimer(candidateGap())
				select {
				case <-gap.C:
				case <-ctx.Done():
					gap.Stop()
				}
			}
			select {
			case slots <- struct{}{}:
			case <-ctx.Done():
			}
			if ctx.Err() != nil {
				for _, rest := range tags[i:] {
					results <- candidateResult{tag: rest}
				}
				return
			}
			go probe(tag)
		}
	}()
	best := ""
	bestLatency := int64(0)
	var settle <-chan time.Time
	var settleTimer *time.Timer
	defer func() {
		if settleTimer != nil {
			settleTimer.Stop()
		}
	}()
	preferredPending := preferred != ""
	var preferredResult *candidateResult
	for remaining := len(tags); remaining > 0; remaining-- {
		select {
		case <-ctx.Done():
			if best != "" {
				return best, nil
			}
			return "", ctx.Err()
		case <-settle:
			if best != "" {
				return best, nil
			}
		case result := <-results:
			if result.tag == preferred {
				preferredPending = false
				copy := result
				preferredResult = &copy
			}
			if result.latency != nil && (best == "" || stable && priority[result.tag] < priority[best] || !stable && *result.latency < bestLatency) {
				best, bestLatency = result.tag, *result.latency
			}
			// A slower working member may still be within its configured timeout.
			// Keep a small part of the first-flow deadline for the actual dial.
			if best != "" && settle == nil {
				wait := 500 * time.Millisecond
				if previous != "" && previous == preferred && preferredPending {
					wait = max(wait, time.Duration(f.options.ProbeTimeoutMs)*time.Millisecond)
				}
				if deadline, ok := ctx.Deadline(); ok {
					remaining := time.Until(deadline)
					wait = min(wait, remaining-min(remaining/3, 500*time.Millisecond))
				}
				settleTimer = time.NewTimer(wait)
				settle = settleTimer.C
			}
			if previous != "" && result.tag == previous && result.latency != nil {
				return previous, nil
			}
			if (f.options.Selection == "preferred" || stable) && !preferredPending {
				if preferredResult != nil && preferredResult.latency != nil {
					return preferredResult.tag, nil
				}
				if best != "" {
					return best, nil
				}
			}
		}
	}
	if best == "" {
		return "", errors.New("folder_has_no_healthy_exit")
	}
	return best, nil
}

// Call with f.mu held. Retain the gate lock through publication so a concurrent
// transport replacement cannot make a result describe its successor.
func (f *folderGate) recordCandidateLocked(gate *exitGate, result ProbeResult, epoch int64) bool {
	gate.mu.Lock()
	defer gate.mu.Unlock()
	if gate.closed || gate.phase != "ready" || gate.transportGeneration != result.transportGeneration || f.networkEpoch != epoch || result.HTTPSLatencyMs == nil {
		return false
	}
	sample := f.health[gate.tag]
	sample.latency = *result.HTTPSLatencyMs
	sample.checked = time.Now()
	sample.transportGeneration = result.transportGeneration
	sample.gate = gate
	sample.failedUntil = time.Time{}
	sample.observe(sample.checked, true)
	f.health[gate.tag] = sample
	return true
}

func (f *folderGate) failedEpoch(tag string, epoch int64) {
	f.mu.Lock()
	defer f.mu.Unlock()
	if epoch != f.networkEpoch {
		return
	}
	f.markFailureLocked(tag)
}

func (f *folderGate) failureThreshold() int {
	if f.options.FailedChecksBeforeRecovery == 0 {
		return 2
	}
	return f.options.FailedChecksBeforeRecovery
}

// A timed-out confirmation is evidence for ranking, but it does not permit
// tearing down an existing transport or its open streams on the first miss.
func (f *folderGate) candidateMiss(gate *exitGate, result ProbeResult, epoch int64) (valid, confirmed bool) {
	f.mu.Lock()
	defer f.mu.Unlock()
	gate.mu.Lock()
	defer gate.mu.Unlock()
	if f.networkEpoch != epoch || gate.closed || gate.phase != "ready" || gate.transportGeneration != result.transportGeneration {
		return false, false
	}
	failures := gate.healthFailures
	if f.selected == gate.tag {
		f.failures = nextHealthFailures(f.failures, result)
		failures = f.failures
	}
	if failures >= f.failureThreshold() || (f.selected != gate.tag && gate.active == 0) {
		f.markFailureLocked(gate.tag)
		return true, true
	}
	sample := f.health[gate.tag]
	sample.observe(time.Now(), false)
	f.health[gate.tag] = sample
	return true, false
}

func (f *folderGate) probeCandidate(ctx context.Context, gate *exitGate, epoch int64) ProbeResult {
	for attempt := 0; ; attempt++ {
		result := probeGate(ctx, gate, f.options.ProbeURL, f.options.ProbeTimeoutMs)
		if !probeNeedsRecovery(result) || ctx.Err() != nil {
			return result
		}
		valid, confirmed := f.candidateMiss(gate, result, epoch)
		if !valid {
			return ProbeResult{Reason: "exit_transport_changed"}
		}
		if confirmed {
			if gate.recoverAt(ctx, result.transportGeneration) == nil {
				result = probeGate(ctx, gate, f.options.ProbeURL, f.options.ProbeTimeoutMs)
				if ctx.Err() == nil && probeNeedsRecovery(result) {
					f.failedProbe(gate, result, epoch)
				}
			}
			return result
		}
		// At most one confirmation in this selection. Further checks retain
		// their normal cadence even when a higher threshold was requested.
		if attempt != 0 {
			return result
		}
		gap := time.NewTimer(candidateGap())
		select {
		case <-ctx.Done():
			gap.Stop()
			return ProbeResult{Reason: "operation_cancelled"}
		case <-gap.C:
		}
	}
}

// A completed probe can wait behind a transport replacement before the
// selector obtains its lock. Never apply the old penalty to the new pool.
func (f *folderGate) failedProbe(gate *exitGate, result ProbeResult, epoch int64) {
	f.mu.Lock()
	defer f.mu.Unlock()
	gate.mu.Lock()
	defer gate.mu.Unlock()
	if epoch == f.networkEpoch && !gate.closed && gate.phase == "ready" && gate.transportGeneration == result.transportGeneration {
		f.markFailureLocked(gate.tag)
	}
}

func (f *folderGate) markFailureLocked(tag string) {
	now := time.Now()
	sample := f.health[tag]
	sample.latency = 0
	sample.observe(now, false)
	sample.failedUntil = now.Add(time.Duration(f.options.CooldownMs) * time.Millisecond)
	f.health[tag] = sample
}

func (f *folderGate) fallback(ctx context.Context) adapter.Outbound {
	if ctx.Err() != nil {
		return nil
	}
	m := adapter.ContextFrom(ctx)
	var out adapter.Outbound
	if m != nil && !m.LerNETProtected && m.LerNETFallback == "direct" {
		out = f.direct
	}
	emitFallback(m != nil && m.LerNETProtected, out)
	return out
}

// A failed business dial is ambiguous. A service may refuse connections while
// other streams on the same provider are healthy. Share at most one scheduled
// HTTPS check within the original flow budget. Only a verified change in
// transport, selection or availability warrants trying the selector again.
func (f *folderGate) recheckDial(ctx context.Context, gate *exitGate, epoch, generation int64) bool {
	if ctx.Err() != nil {
		return false
	}
	f.mu.Lock()
	if f.networkEpoch != epoch || f.pending >= f.options.MaxPendingFlows {
		f.mu.Unlock()
		return false
	}
	f.pending++
	defer func() { f.mu.Lock(); f.pending--; f.mu.Unlock() }()
	same := f.selected == gate.tag && f.health[gate.tag].transportGeneration == generation
	f.mu.Unlock()

	if same {
		if done := f.checkHealth(); done != nil {
			select {
			case <-ctx.Done():
				return false
			case <-done:
			}
		}
	}
	f.mu.Lock()
	defer f.mu.Unlock()
	if ctx.Err() != nil || epoch != f.networkEpoch {
		return false
	}
	sample := f.health[gate.tag]
	return f.selected != gate.tag || sample.transportGeneration != generation ||
		sample.latency == 0 || !gate.matchesGeneration(generation)
}

func (f *folderGate) DialContext(ctx context.Context, network string, destination M.Socksaddr) (net.Conn, error) {
	budget := newFlowBudget(ctx, f.ctx, time.Duration(f.options.FirstFlowTimeoutMs)*time.Millisecond)
	transferred := false
	defer func() {
		if !transferred {
			budget.close()
		}
	}()
	ctx = budget
	finish := func(conn net.Conn) (net.Conn, error) {
		if err := budget.connected(); err != nil {
			_ = conn.Close()
			return nil, err
		}
		transferred = true
		return &budgetConn{Conn: conn, budget: budget}, nil
	}
	probe, _ := ctx.Value(probeContextKey{}).(bool)
	if probe {
		f.mu.Lock()
		tag := f.selected
		f.mu.Unlock()
		if tag == "" {
			return nil, ErrSleeping
		}
		gate, err := f.registry.gate(tag)
		if err != nil {
			return nil, err
		}
		conn, err := gate.DialContext(ctx, network, destination)
		if err != nil {
			return nil, err
		}
		return finish(conn)
	}
	// The folder owns fallback. A member must never choose Direct ahead of it.
	deadline := context.WithValue(ctx, folderMemberKey{}, true)
	var last error
	for attempt := 0; attempt <= len(f.options.CandidateTags); attempt++ {
		gate, err := f.choose(deadline)
		if err != nil {
			last = err
			break
		}
		f.mu.Lock()
		epoch := f.networkEpoch
		generation := f.health[gate.tag].transportGeneration
		f.mu.Unlock()
		conn, err := gate.DialContext(deadline, network, destination)
		if err == nil {
			return finish(conn)
		}
		last = err
		if !f.recheckDial(deadline, gate, epoch, generation) {
			return nil, err
		}
	}
	if direct := f.fallback(ctx); direct != nil {
		conn, dialErr := direct.DialContext(deadline, network, destination)
		if dialErr == nil {
			observeFlow(ctx, direct.Tag(), "direct_fallback")
			return finish(conn)
		}
		return conn, dialErr
	}
	return nil, last
}

func (f *folderGate) ListenPacket(ctx context.Context, destination M.Socksaddr) (net.PacketConn, error) {
	budget := newFlowBudget(ctx, f.ctx, time.Duration(f.options.FirstFlowTimeoutMs)*time.Millisecond)
	transferred := false
	defer func() {
		if !transferred {
			budget.close()
		}
	}()
	ctx = budget
	finish := func(conn net.PacketConn) (net.PacketConn, error) {
		if err := budget.connected(); err != nil {
			_ = conn.Close()
			return nil, err
		}
		transferred = true
		return &budgetPacketConn{PacketConn: conn, budget: budget}, nil
	}
	deadline := context.WithValue(ctx, folderMemberKey{}, true)
	var err error
	for attempt := 0; attempt <= len(f.options.CandidateTags); attempt++ {
		gate, chooseErr := f.choose(deadline)
		err = chooseErr
		if err != nil {
			break
		}
		f.mu.Lock()
		epoch := f.networkEpoch
		generation := f.health[gate.tag].transportGeneration
		f.mu.Unlock()
		var conn net.PacketConn
		conn, err = gate.ListenPacket(deadline, destination)
		if err == nil {
			return finish(conn)
		}
		if !f.recheckDial(deadline, gate, epoch, generation) {
			return nil, err
		}
	}
	if direct := f.fallback(ctx); direct != nil {
		conn, dialErr := direct.ListenPacket(deadline, destination)
		if dialErr == nil {
			observeFlow(ctx, direct.Tag(), "direct_fallback")
			return finish(conn)
		}
		return conn, dialErr
	}
	return nil, err
}

// Background checks do not wake a cold exit or reset its business idle timer.
func (f *folderGate) checkHealth() <-chan struct{} {
	f.mu.Lock()
	tag := f.selected
	if f.healthChecking {
		done := f.healthDone
		f.mu.Unlock()
		return done
	}
	if tag == "" || f.backupChecking || f.selection != nil || time.Now().Before(f.nextHealth) {
		f.mu.Unlock()
		return nil
	}
	f.nextHealth = time.Now().Add(healthInterval(f.options.ProbeMinIntervalMs, f.options.ProbeMaxIntervalMs))
	f.healthChecking = true
	done := make(chan struct{})
	f.healthDone = done
	ctx, cancel := context.WithCancel(f.ctx)
	f.healthCancel = cancel
	epoch := f.networkEpoch
	f.mu.Unlock()
	budget := f.options.ActiveProbeTimeoutMs
	if budget == 0 {
		budget = 4000
	}
	go func() {
		defer close(done)
		defer cancel()
		defer func() {
			f.mu.Lock()
			if f.healthDone == done {
				f.healthChecking = false
				f.healthDone = nil
				f.healthCancel = nil
			}
			f.mu.Unlock()
		}()
		gate, err := f.registry.gate(tag)
		started := time.Now()
		result := ProbeResult{Reason: "exit_unavailable"}
		if err == nil {
			result = probeGate(ctx, gate, f.options.ProbeURL, budget)
		}
		measured := time.Since(started).Milliseconds()
		host := probeHost(f.options.ProbeURL)
		f.mu.Lock()
		if f.selected != tag || f.networkEpoch != epoch {
			f.mu.Unlock()
			noteHealth("edge", "stale", "", "https", "", host, measured)
			return
		}
		if result.HTTPSLatencyMs != nil {
			valid := f.recordCandidateLocked(gate, result, epoch)
			if valid {
				f.failures = 0
			}
			f.mu.Unlock()
			if valid {
				noteHealth("state", "ok", "", "https", "", host, *result.HTTPSLatencyMs)
			} else {
				noteHealth("edge", "stale", "", "https", "", host, measured)
			}
			return
		}
		if result.Reason == "exit_sleeping" || result.Reason == "operation_cancelled" || result.Reason == "exit_transport_changed" {
			reason := result.Reason
			f.mu.Unlock()
			noteHealth("state", "skip", reason, "https", "", host, measured)
			return
		}
		if gate != nil && !gate.matchesGeneration(result.transportGeneration) {
			f.mu.Unlock()
			noteHealth("edge", "stale", "", "https", "", host, measured)
			return
		}
		if !probeNeedsRecovery(result) {
			f.failures = nextHealthFailures(f.failures, result)
			reason := result.Reason
			f.mu.Unlock()
			noteHealth("state", "skip", reason, "https", "", host, measured)
			return
		}
		threshold := f.failureThreshold()
		f.failures = nextHealthFailures(f.failures, result)
		failures := f.failures
		if f.failures < threshold {
			sample := f.health[tag]
			sample.observe(time.Now(), false)
			f.health[tag] = sample
			f.mu.Unlock()
			noteHealth("state", "below", result.Reason, "https", "f"+itoa(failures), host, measured)
			return
		}
		f.markFailureLocked(tag)
		f.mu.Unlock()
		state := "f" + itoa(failures)
		noteHealth("edge", "attempt", result.Reason, "https", state, host, measured)
		// Restart the dead pool and prove HTTPS again before reporting healthy.
		recovered := false
		if gate == nil {
			noteHealth("edge", "fail", "exit_unavailable", "recover", state, "", 0)
		} else if err := gate.recoverAt(ctx, result.transportGeneration); err != nil {
			noteRecovery(err, state)
		} else {
			noteRecovery(nil, state)
			recovered = true
		}
		if !recovered {
			return
		}
		result = probeGate(ctx, gate, f.options.ProbeURL, budget)
		f.mu.Lock()
		valid := f.selected == tag && f.networkEpoch == epoch
		if valid && result.HTTPSLatencyMs != nil {
			valid = f.recordCandidateLocked(gate, result, epoch)
			if valid {
				f.failures = 0
			}
		} else if valid && probeNeedsRecovery(result) {
			valid = gate.matchesGeneration(result.transportGeneration)
			if valid {
				f.markFailureLocked(tag)
			}
		}
		f.mu.Unlock()
		switch {
		case !valid:
			noteHealth("edge", "stale", "", "https", state, host, 0)
		case result.HTTPSLatencyMs != nil:
			noteHealth("state", "ok", "", "https", state, host, *result.HTTPSLatencyMs)
		default:
			noteHealth("edge", "fail", result.Reason, "https", state, host, 0)
		}
	}()
	return done
}

func (f *folderGate) invalidateNetwork() {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.networkEpoch++
	// Never attach flows on the new network to work started on the old one.
	if f.selection != nil {
		f.selection.cancel()
		f.selection = nil
	}
	if f.healthCancel != nil {
		f.healthCancel()
		f.healthCancel = nil
		f.healthChecking = false
		f.healthDone = nil
	}
	if f.backupCancel != nil {
		f.backupCancel()
		f.backupCancel = nil
		f.backupChecking = false
	}
	clear(f.health)
	f.failures = 0
	f.nextBackup = time.Time{}
	f.nextHealth = time.Time{}
}

// fastSwitchAllowed: a faster neighbour replaces a healthy exit only with a gain of at least
// MinGainMs AND MinGainPercent, and at most once per SwitchMinIntervalMs (defaults 40 ms, 25 %, 10 min).
func (f *folderGate) fastSwitchAllowed(currentMs, candidateMs int64, now time.Time) bool {
	minMs, minPercent, interval := f.options.MinGainMs, f.options.MinGainPercent, f.options.SwitchMinIntervalMs
	if minMs == 0 {
		minMs = 40
	}
	if minPercent == 0 {
		minPercent = 25
	}
	if interval == 0 {
		interval = 600000
	}
	if currentMs <= 0 || candidateMs <= 0 {
		return false
	}
	gain := currentMs - candidateMs
	if gain < minMs || gain*100 < currentMs*minPercent {
		return false
	}
	return f.lastFastSwitch.IsZero() || now.Sub(f.lastFastSwitch) >= time.Duration(interval)*time.Millisecond
}

// backupCheckGap is a variable so tests can make it zero.
var backupCheckGap = func() time.Duration { return healthInterval(45000, 300000) }

// checkBackup checks one backup candidate: always (also on mobile data), one at a time and never
// together with the active exit's check, at a random pace. A cold exit is never woken for it.
func (f *folderGate) checkBackup() {
	if !f.options.BackupChecks {
		return
	}
	f.mu.Lock()
	now := time.Now()
	if f.selected == "" || f.backupChecking || f.healthChecking || f.selection != nil || now.Before(f.nextBackup) {
		f.mu.Unlock()
		return
	}
	backups := make([]string, 0, len(f.options.CandidateTags))
	for _, tag := range f.options.CandidateTags {
		if tag != f.selected {
			backups = append(backups, tag)
		}
	}
	if len(backups) == 0 {
		f.mu.Unlock()
		return
	}
	f.backupCursor = (f.backupCursor + 1) % len(backups)
	tag := backups[f.backupCursor]
	f.nextBackup = now.Add(backupCheckGap())
	f.backupChecking = true
	ctx, cancel := context.WithTimeout(f.ctx, time.Duration(f.options.ProbeTimeoutMs)*time.Millisecond)
	f.backupCancel = cancel
	epoch := f.networkEpoch
	selected := f.selected
	f.mu.Unlock()
	go func() {
		defer cancel()
		defer func() {
			f.mu.Lock()
			if epoch == f.networkEpoch {
				f.backupChecking = false
				f.backupCancel = nil
			}
			f.mu.Unlock()
		}()
		gate, err := f.registry.gate(tag)
		if err != nil || gate.coldExit() {
			return
		}
		if err = gate.wake(ctx); err != nil {
			if ctx.Err() == nil && !errors.Is(err, ErrBusy) && !errors.Is(err, context.Canceled) {
				f.failedEpoch(tag, epoch)
			}
			return
		}
		result := probeGate(ctx, gate, f.options.ProbeURL, f.options.ProbeTimeoutMs)
		if result.HTTPSLatencyMs == nil {
			if f.ctx.Err() == nil && probeNeedsRecovery(result) {
				f.failedProbe(gate, result, epoch)
			}
			return
		}
		f.mu.Lock()
		defer f.mu.Unlock()
		if !f.recordCandidateLocked(gate, result, epoch) || f.options.Strategy != "fast" || f.selected != selected {
			return
		}
		current := f.health[selected]
		fresh := current.latency > 0 && time.Since(current.checked) < time.Duration(f.options.HealthTTLms)*time.Millisecond
		if fresh && f.fastSwitchAllowed(current.latency, *result.HTTPSLatencyMs, time.Now()) {
			// New flows use the faster exit; open ones finish on the old one.
			f.selected = tag
			f.lastFastSwitch = time.Now()
		}
	}()
}

func (f *folderGate) status() any {
	f.mu.Lock()
	defer f.mu.Unlock()
	return struct {
		Tag          string `json:"tag"`
		SelectedTag  string `json:"selected_tag,omitempty"`
		PendingFlows int    `json:"pending_flows"`
		Failures     int    `json:"failures"`
	}{f.options.Tag, f.selected, f.pending, f.failures}
}

// coldExit: a cold exit sleeps until user traffic needs it; maintenance never wakes it.
func (g *exitGate) coldExit() bool {
	g.mu.Lock()
	defer g.mu.Unlock()
	return g.limits.Mode == "cold"
}
