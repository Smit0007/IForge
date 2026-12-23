"use client";

import { useEffect, useState, type FormEvent } from "react";
import { ArrowRight, Eye, EyeOff, Loader2, MailCheck } from "lucide-react";
import type { AuthResponse } from "@/types/api";
import {
  ApiError,
  login,
  register,
  sendSignupOtp,
  verifySignupOtp,
} from "@/lib/api";
import { ErrorPanel } from "./ErrorPanel";
import { cn } from "@/lib/utils";

interface AuthViewProps {
  onSuccess: (auth: AuthResponse) => void;
  initialMode?: "login" | "register";
}

interface FieldErrors {
  fullName?: string;
  email?: string;
  password?: string;
}

const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

export function AuthView({ onSuccess, initialMode = "login" }: AuthViewProps) {
  const [mode, setMode] = useState<"login" | "register">(initialMode);
  const [fullName, setFullName] = useState("");
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [showPassword, setShowPassword] = useState(false);
  const [fieldErrors, setFieldErrors] = useState<FieldErrors>({});
  const [formError, setFormError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const [pendingAuth, setPendingAuth] = useState<AuthResponse | null>(null);
  const [otpCode, setOtpCode] = useState("");
  const [otpNotice, setOtpNotice] = useState<string | null>(null);
  const [resendCooldown, setResendCooldown] = useState(0);

  useEffect(() => {
    if (resendCooldown <= 0) return;
    const timer = window.setTimeout(
      () => setResendCooldown((prev) => Math.max(0, prev - 1)),
      1000,
    );
    return () => window.clearTimeout(timer);
  }, [resendCooldown]);

  const switchMode = (next: "login" | "register") => {
    setMode(next);
    setFieldErrors({});
    setFormError(null);
    setPendingAuth(null);
    setOtpCode("");
    setOtpNotice(null);
  };

  const validate = (): boolean => {
    const errors: FieldErrors = {};
    if (mode === "register" && fullName.trim().length < 2) {
      errors.fullName = "Enter your full name (at least 2 characters).";
    }
    if (!EMAIL_RE.test(email.trim())) {
      errors.email = "Enter a valid email address.";
    }
    if (password.length < (mode === "register" ? 8 : 1)) {
      errors.password =
        mode === "register"
          ? "Password must be at least 8 characters."
          : "Enter your password.";
    }
    setFieldErrors(errors);
    return Object.keys(errors).length === 0;
  };

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    setFormError(null);
    if (!validate()) return;

    setSubmitting(true);
    try {
      const auth =
        mode === "login"
          ? await login({ email: email.trim(), password })
          : await register({
              email: email.trim(),
              fullName: fullName.trim(),
              password,
            });
      if (mode === "register" && auth.user && !auth.user.emailVerified) {
        setPendingAuth(auth);
        setOtpNotice(
          `We sent a 6-digit verification code to ${auth.user.email}.`,
        );
        setResendCooldown(60);
        return;
      }
      onSuccess(auth);
    } catch (err) {
      if (err instanceof ApiError) {
        if (Object.keys(err.fieldErrors).length > 0) {
          setFieldErrors({
            fullName: err.fieldErrors.fullName,
            email: err.fieldErrors.email,
            password: err.fieldErrors.password,
          });
        }
        setFormError(err.message);
      } else {
        setFormError(
          err instanceof Error
            ? err.message
            : "Unable to authenticate. Try again.",
        );
      }
    } finally {
      setSubmitting(false);
    }
  };

  const handleVerifyOtp = async (e: FormEvent) => {
    e.preventDefault();
    if (!pendingAuth) return;
    setFormError(null);
    const cleaned = otpCode.replace(/\D/g, "").slice(0, 6);
    if (cleaned.length !== 6) {
      setFormError("Enter the 6-digit verification code.");
      return;
    }
    setSubmitting(true);
    try {
      const res = await verifySignupOtp(pendingAuth.user.email, cleaned);
      if (res.verified) {
        onSuccess({
          ...pendingAuth,
          user: { ...pendingAuth.user, emailVerified: true },
        });
      } else {
        setFormError("Verification code could not be confirmed.");
      }
    } catch (err) {
      setFormError(
        err instanceof Error ? err.message : "Invalid verification code.",
      );
    } finally {
      setSubmitting(false);
    }
  };

  const handleResendOtp = async () => {
    if (!pendingAuth || resendCooldown > 0) return;
    setFormError(null);
    try {
      await sendSignupOtp(pendingAuth.user.email);
      setOtpNotice(`A new 6-digit code was sent to ${pendingAuth.user.email}.`);
      setResendCooldown(60);
    } catch (err) {
      setFormError(
        err instanceof Error ? err.message : "Unable to resend code.",
      );
    }
  };

  return (
    <div className="mx-auto flex min-h-[calc(100dvh-var(--header-height))] max-w-editorial items-center px-4 py-12 sm:px-6 lg:px-8">
      <div className="grid w-full grid-cols-1 gap-12 lg:grid-cols-12 lg:items-center">
        {/* Editorial introduction */}
        <section className="lg:col-span-6 space-y-6 motion-fade-up">
          <h1 className="editorial-headline text-display">
            Orchestrate <span className="editorial-accent">multi-agent</span>{" "}
            document work.
          </h1>
          <p className="editorial-body">
            Submit structured objectives, upload reference documents, and
            inspect every planner, researcher, and critic execution step over a
            live event stream with zero-Redis caching.
          </p>
          <div className="grid grid-cols-2 gap-6 hairline-t pt-6 max-w-md">
            <div>
              <p className="text-xs text-ink-muted">Transport</p>
              <p className="mt-1 text-sm font-medium text-ink-primary">
                Real-time SSE stream
              </p>
            </div>
            <div>
              <p className="text-xs text-ink-muted">Persistence</p>
              <p className="mt-1 text-sm font-medium text-ink-primary">
                PostgreSQL + pgvector
              </p>
            </div>
          </div>
        </section>

        {/* Auth form panel */}
        <section className="lg:col-span-5 lg:col-start-8 motion-fade-up motion-stagger-2">
          <div className="surface-panel p-6 sm:p-8">
            <div
              role="tablist"
              aria-label="Authentication mode"
              className="mb-6 grid grid-cols-2 hairline-b"
            >
              {(["login", "register"] as const).map((tab) => {
                const active = mode === tab;
                return (
                  <button
                    key={tab}
                    role="tab"
                    type="button"
                    aria-selected={active}
                    onClick={() => switchMode(tab)}
                    className={cn(
                      "focus-ring relative pb-3 text-sm font-medium transition-colors duration-fast",
                      active
                        ? "text-ink-primary"
                        : "text-ink-muted hover:text-ink-primary",
                    )}
                  >
                    {tab === "login" ? "Sign in" : "Create account"}
                    {active && (
                      <span
                        aria-hidden="true"
                        className="absolute inset-x-0 -bottom-px h-0.5 bg-accent"
                      />
                    )}
                  </button>
                );
              })}
            </div>

            {formError && (
              <ErrorPanel
                title={
                  mode === "login" ? "Sign in failed" : "Registration failed"
                }
                message={formError}
                onDismiss={() => setFormError(null)}
                className="mb-5"
              />
            )}

            {pendingAuth ? (
              <form
                key="otp"
                onSubmit={handleVerifyOtp}
                noValidate
                className="space-y-4 motion-fade-in"
              >
                <div className="flex items-start gap-3">
                  <MailCheck
                    className="mt-0.5 h-5 w-5 shrink-0 text-accent"
                    aria-hidden="true"
                  />
                  <div>
                    <h2 className="text-base font-semibold text-ink-primary">
                      Verify your email
                    </h2>
                    <p className="mt-1 text-xs leading-relaxed text-ink-muted">
                      {otpNotice ??
                        `Enter the 6-digit code sent to ${pendingAuth.user.email}.`}
                    </p>
                  </div>
                </div>

                <div>
                  <label
                    htmlFor="auth-otp"
                    className="mb-1.5 block text-xs font-medium text-ink-primary"
                  >
                    6-digit verification code
                  </label>
                  <input
                    id="auth-otp"
                    type="text"
                    inputMode="numeric"
                    autoComplete="one-time-code"
                    maxLength={6}
                    value={otpCode}
                    onChange={(e) =>
                      setOtpCode(e.target.value.replace(/\D/g, "").slice(0, 6))
                    }
                    placeholder="000000"
                    className="input-hairline text-center tracking-[0.35em] tabular-nums-ui"
                  />
                </div>

                <button
                  type="submit"
                  disabled={submitting}
                  className="btn-primary w-full py-3"
                >
                  {submitting ? (
                    <>
                      <Loader2
                        className="h-4 w-4 animate-spin"
                        aria-hidden="true"
                      />
                      <span>Verifying...</span>
                    </>
                  ) : (
                    <>
                      <span>Verify &amp; continue</span>
                      <ArrowRight className="h-4 w-4" aria-hidden="true" />
                    </>
                  )}
                </button>

                <div className="flex items-center justify-between pt-1 text-xs">
                  <button
                    type="button"
                    onClick={() => switchMode("register")}
                    className="text-ink-muted hover:text-ink-primary focus-ring"
                  >
                    Back
                  </button>
                  <button
                    type="button"
                    onClick={handleResendOtp}
                    disabled={resendCooldown > 0}
                    className="text-ink-primary hover:text-accent disabled:text-ink-muted focus-ring"
                  >
                    {resendCooldown > 0
                      ? `Resend in ${resendCooldown}s`
                      : "Resend code"}
                  </button>
                </div>
              </form>
            ) : (
            <form
              key={mode}
              onSubmit={handleSubmit}
              noValidate
              className="space-y-4 motion-fade-in"
            >
              {mode === "register" && (
                <div>
                  <label
                    htmlFor="auth-fullname"
                    className="mb-1.5 block text-xs font-medium text-ink-primary"
                  >
                    Full name
                  </label>
                  <input
                    id="auth-fullname"
                    name="fullName"
                    type="text"
                    autoComplete="name"
                    value={fullName}
                    onChange={(e) => {
                      setFullName(e.target.value);
                      if (fieldErrors.fullName) {
                        setFieldErrors((p) => ({ ...p, fullName: undefined }));
                      }
                    }}
                    placeholder="Elena Vance"
                    className={cn(
                      "input-hairline",
                      fieldErrors.fullName && "border-danger",
                    )}
                    aria-invalid={Boolean(fieldErrors.fullName)}
                    aria-describedby={
                      fieldErrors.fullName ? "auth-fullname-err" : undefined
                    }
                    disabled={submitting}
                  />
                  {fieldErrors.fullName && (
                    <p
                      id="auth-fullname-err"
                      className="mt-1.5 text-xs text-danger"
                    >
                      {fieldErrors.fullName}
                    </p>
                  )}
                </div>
              )}

              <div>
                <label
                  htmlFor="auth-email"
                  className="mb-1.5 block text-xs font-medium text-ink-primary"
                >
                  Email address
                </label>
                <input
                  id="auth-email"
                  name="email"
                  type="email"
                  autoComplete="email"
                  value={email}
                  onChange={(e) => {
                    setEmail(e.target.value);
                    if (fieldErrors.email) {
                      setFieldErrors((p) => ({ ...p, email: undefined }));
                    }
                  }}
                  placeholder="you@company.com"
                  className={cn(
                    "input-hairline",
                    fieldErrors.email && "border-danger",
                  )}
                  aria-invalid={Boolean(fieldErrors.email)}
                  aria-describedby={
                    fieldErrors.email ? "auth-email-err" : undefined
                  }
                  disabled={submitting}
                />
                {fieldErrors.email && (
                  <p id="auth-email-err" className="mt-1.5 text-xs text-danger">
                    {fieldErrors.email}
                  </p>
                )}
              </div>

              <div>
                <label
                  htmlFor="auth-password"
                  className="mb-1.5 block text-xs font-medium text-ink-primary"
                >
                  Password
                </label>
                <div className="relative">
                  <input
                    id="auth-password"
                    name="password"
                    type={showPassword ? "text" : "password"}
                    autoComplete={
                      mode === "login" ? "current-password" : "new-password"
                    }
                    value={password}
                    onChange={(e) => {
                      setPassword(e.target.value);
                      if (fieldErrors.password) {
                        setFieldErrors((p) => ({ ...p, password: undefined }));
                      }
                    }}
                    placeholder={
                      mode === "register"
                        ? "Minimum 8 characters"
                        : "Enter your password"
                    }
                    className={cn(
                      "input-hairline pr-10",
                      fieldErrors.password && "border-danger",
                    )}
                    aria-invalid={Boolean(fieldErrors.password)}
                    aria-describedby={
                      fieldErrors.password ? "auth-password-err" : undefined
                    }
                    disabled={submitting}
                  />
                  <button
                    type="button"
                    onClick={() => setShowPassword((prev) => !prev)}
                    className="focus-ring absolute inset-y-0 right-0 flex items-center px-3 text-ink-muted hover:text-ink-primary"
                    aria-label={
                      showPassword ? "Hide password" : "Show password"
                    }
                  >
                    {showPassword ? (
                      <EyeOff className="h-4 w-4" aria-hidden="true" />
                    ) : (
                      <Eye className="h-4 w-4" aria-hidden="true" />
                    )}
                  </button>
                </div>
                {fieldErrors.password && (
                  <p
                    id="auth-password-err"
                    className="mt-1.5 text-xs text-danger"
                  >
                    {fieldErrors.password}
                  </p>
                )}
              </div>

              <button
                type="submit"
                disabled={submitting}
                className="btn-primary w-full py-3 mt-2"
              >
                {submitting ? (
                  <>
                    <Loader2
                      className="h-4 w-4 animate-spin"
                      aria-hidden="true"
                    />
                    <span>
                      {mode === "login" ? "Signing in..." : "Creating..."}
                    </span>
                  </>
                ) : (
                  <>
                    <span>
                      {mode === "login" ? "Sign in" : "Create account"}
                    </span>
                    <ArrowRight className="h-4 w-4" aria-hidden="true" />
                  </>
                )}
              </button>
            </form>
            )}

            <p className="mt-5 text-xs leading-relaxed text-ink-muted">
              When the Spring Boot control plane is unreachable, signing in
              enters an offline preview with sample data so every workflow stays
              testable.
            </p>
          </div>
        </section>
      </div>
    </div>
  );
}
