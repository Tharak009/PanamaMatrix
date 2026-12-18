#include "native_math.h"

#include <float.h>
#include <math.h>
#include <stddef.h>

static int validate_pricing_inputs(
        const void *normals,
        int64_t count,
        double spot,
        double strike,
        double rate,
        double volatility,
        double maturity) {
    if (normals == NULL || count <= 0) {
        return 0;
    }
    if (!isfinite(spot) || spot <= 0.0 || !isfinite(strike) || strike <= 0.0) {
        return 0;
    }
    if (!isfinite(rate) || !isfinite(volatility) || volatility < 0.0
            || !isfinite(maturity) || maturity < 0.0) {
        return 0;
    }
    return 1;
}

static int panama_accumulate_payoff(
        double gaussian_draw,
        double spot,
        double strike,
        double drift,
        double diffusion_scale,
        double maturity,
        int64_t index,
        double *average_payoff) {
    if (!isfinite(gaussian_draw)) {
        return 0;
    }

    double exponent = (maturity == 0.0) ? 0.0 : (drift + diffusion_scale * gaussian_draw);
    if (!isfinite(exponent)) {
        return 0;
    }

    double terminal_price = spot * exp(exponent);
    if (!isfinite(terminal_price) || terminal_price <= 0.0) {
        return 0;
    }

    double payoff = terminal_price - strike;
    if (payoff < 0.0) {
        payoff = 0.0;
    }

    *average_payoff += (payoff - *average_payoff) / (double)(index + 1);
    return isfinite(*average_payoff);
}

static double panama_discount_average(double average_payoff, double rate, double maturity) {
    if (average_payoff == 0.0) {
        return 0.0;
    }

    double discount_exponent = -rate * maturity;
    if (!isfinite(discount_exponent)) {
        return NAN;
    }

    double discount_factor = exp(discount_exponent);
    double premium;
    if (isfinite(discount_factor) && discount_factor >= DBL_MIN) {
        premium = average_payoff * discount_factor;
    } else {
        // Recover representable discounted payoffs when exp(-rate * maturity) is subnormal or zero.
        premium = exp(log(average_payoff) + discount_exponent);
    }

    if (!isfinite(premium) || premium == 0.0) {
        return NAN;
    }
    return premium;
}

PANAMA_EXPORT float multiply_values(float a, float b) {
    return a * b;
}

PANAMA_EXPORT float add_values(float a, float b) {
    return a + b;
}

PANAMA_EXPORT float calculate_payoff(float stock, float strike) {
    float payoff = stock - strike;
    return payoff > 0.0f ? payoff : 0.0f;
}

PANAMA_EXPORT int32_t multiply_float_arrays(
        const float *a,
        const float *b,
        float *result,
        int64_t count) {
    if (a == NULL || b == NULL || result == NULL || count <= 0) {
        return -1;
    }
    for (int64_t i = 0; i < count; i++) {
        result[i] = a[i] * b[i];
    }
    return 0;
}

PANAMA_EXPORT int32_t add_float_arrays(
        const float *a,
        const float *b,
        float *result,
        int64_t count) {
    if (a == NULL || b == NULL || result == NULL || count <= 0) {
        return -1;
    }
    for (int64_t i = 0; i < count; i++) {
        result[i] = a[i] + b[i];
    }
    return 0;
}

PANAMA_EXPORT int32_t calculate_call_payoffs(
        const float *terminal_prices,
        float strike,
        float *payoffs,
        int64_t count) {
    if (terminal_prices == NULL || payoffs == NULL || count <= 0
            || !isfinite(strike) || strike < 0.0f) {
        return -1;
    }
    for (int64_t i = 0; i < count; i++) {
        float payoff = terminal_prices[i] - strike;
        payoffs[i] = payoff > 0.0f ? payoff : 0.0f;
    }
    return 0;
}

PANAMA_EXPORT double price_european_call_from_normals(
        const double *normals,
        int64_t count,
        double spot,
        double strike,
        double rate,
        double volatility,
        double maturity) {
    if (!validate_pricing_inputs(normals, count, spot, strike, rate, volatility, maturity)) {
        return NAN;
    }

    double drift = (rate - 0.5 * volatility * volatility) * maturity;
    double diffusion_scale = volatility * sqrt(maturity);
    double average_payoff = 0.0;

    for (int64_t i = 0; i < count; i++) {
        if (!panama_accumulate_payoff(
                normals[i], spot, strike, drift, diffusion_scale, maturity, i, &average_payoff)) {
            return NAN;
        }
    }
    return panama_discount_average(average_payoff, rate, maturity);
}

PANAMA_EXPORT double price_european_call_from_float_normals(
        const float *normals,
        int64_t count,
        double spot,
        double strike,
        double rate,
        double volatility,
        double maturity) {
    if (!validate_pricing_inputs(normals, count, spot, strike, rate, volatility, maturity)) {
        return NAN;
    }

    double drift = (rate - 0.5 * volatility * volatility) * maturity;
    double diffusion_scale = volatility * sqrt(maturity);
    double average_payoff = 0.0;

    for (int64_t i = 0; i < count; i++) {
        if (!panama_accumulate_payoff(
                (double)normals[i], spot, strike, drift, diffusion_scale, maturity, i, &average_payoff)) {
            return NAN;
        }
    }
    return panama_discount_average(average_payoff, rate, maturity);
}
