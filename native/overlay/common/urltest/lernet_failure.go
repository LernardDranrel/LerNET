package urltest

import (
	"context"
	"crypto/tls"
	"crypto/x509"
	"errors"
	"io"
	"net"
	"syscall"
)

// DelayFailure is the shared control response for a failed Android or Windows
// HEAD. Raw URL errors may contain the entire request path, host or credentials.
// Only these fixed descriptions cross the native boundary or reach a caller.
func DelayFailure(err error) string {
	var verification *tls.CertificateVerificationError
	var authority x509.UnknownAuthorityError
	var invalid x509.CertificateInvalidError
	var hostname x509.HostnameError
	var record tls.RecordHeaderError
	var timeout net.Error
	var dns *net.DNSError
	var op *net.OpError
	switch {
	case errors.Is(err, context.Canceled):
		return "context canceled"
	case errors.Is(err, context.DeadlineExceeded), errors.As(err, &timeout) && timeout.Timeout():
		return "i/o timeout"
	case errors.As(err, &verification), errors.As(err, &authority), errors.As(err, &invalid), errors.As(err, &hostname):
		return "certificate verification failed"
	case errors.As(err, &dns):
		return "dns lookup failed"
	case errors.As(err, &record):
		return "tls handshake failed"
	case errors.Is(err, syscall.ECONNRESET), errors.Is(err, io.ErrUnexpectedEOF), errors.Is(err, io.EOF):
		return "connection interrupted"
	case errors.Is(err, syscall.ECONNREFUSED):
		return "connection refused"
	case errors.Is(err, syscall.ENETUNREACH), errors.Is(err, syscall.EHOSTUNREACH):
		return "network is unreachable"
	case errors.As(err, &op) && op.Op == "dial":
		return "dial failed"
	default:
		return "request failed"
	}
}
