#ifndef PANAMAMATRIX_NATIVE_MATH_H
#define PANAMAMATRIX_NATIVE_MATH_H

#include <stdint.h>

#ifdef _WIN32
#define PANAMA_EXPORT __declspec(dllexport)
#else
#define PANAMA_EXPORT
#endif

#ifdef __cplusplus
extern "C" {
#endif

/**
 * Multiplies two single-precision floating-point values.
 */
PANAMA_EXPORT float multiply_values(float a, float b);

/**
 * Adds two single-precision floating-point values.
 */
PANAMA_EXPORT float add_values(float a, float b);

/**
 * Computes the European call option payoff max(stock - strike, 0).
 */
PANAMA_EXPORT float calculate_payoff(float stock, float strike);

/**
 * Element-wise multiplication across contiguous float buffers: result[i] = a[i] * b[i].
 * Returns 0 on success, or -1 if any pointer is NULL or count <= 0.
 */
PANAMA_EXPORT int32_t multiply_float_arrays(
        const float *a,
        const float *b,
        float *result,
        int64_t count);

/**
 * Element-wise addition across contiguous float buffers: result[i] = a[i] + b[i].
 * Returns 0 on success, or -1 if any pointer is NULL or count <= 0.
 */
PANAMA_EXPORT int32_t add_float_arrays(
        const float *a,
        const float *b,
        float *result,
        int64_t count);

/**
 * Computes European call payoffs across a contiguous float buffer:
 * payoffs[i] = max(terminal_prices[i] - strike, 0).
 * Returns 0 on success, or -1 on NULL pointers, count <= 0, or non-finite/negative strike.
 */
PANAMA_EXPORT int32_t calculate_call_payoffs(
        const float *terminal_prices,
        float strike,
        float *payoffs,
        int64_t count);

/**
 * Prices a European call option from pre-generated standard normal (double) draws
 * using risk-neutral geometric Brownian motion.
 * Returns NAN if inputs or intermediate values are invalid/non-finite.
 */
PANAMA_EXPORT double price_european_call_from_normals(
        const double *normals,
        int64_t count,
        double spot,
        double strike,
        double rate,
        double volatility,
        double maturity);

/**
 * Prices a European call option from pre-generated standard normal (float) draws
 * stored in an off-heap native buffer.
 * Returns NAN if inputs or intermediate values are invalid/non-finite.
 */
PANAMA_EXPORT double price_european_call_from_float_normals(
        const float *normals,
        int64_t count,
        double spot,
        double strike,
        double rate,
        double volatility,
        double maturity);

#ifdef __cplusplus
}
#endif

#endif /* PANAMAMATRIX_NATIVE_MATH_H */
