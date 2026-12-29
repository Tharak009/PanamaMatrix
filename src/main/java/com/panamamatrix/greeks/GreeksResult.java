package com.panamamatrix.greeks;

/**
 * European call sensitivities per underlying unit. Undefined derivatives use
 * {@link Double#NaN}. Vega is per absolute volatility point and theta is per
 * elapsed calendar day on a 365-day basis.
 */
public record GreeksResult(
        double delta,
        double gamma,
        double vegaPerPoint,
        double thetaPerDay) {
}
