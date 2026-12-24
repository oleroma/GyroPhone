package com.oleroma.gyrophone.ui

/**
 * How the water behind the pad looks. `field`: a texel a cell, red the height, green and blue the slope
 * ([com.oleroma.gyrophone.core.engine.WaveField.picture]). A crest carries the waves' colour and catches a
 * light from the upper left on the side that faces it, a trough lies in shade; `soft` goes from a narrow glint to
 * an even glow. Only as much is drawn as there is wave: flat water is clear.
 */
internal const val WAVE_SOURCE = """
uniform shader field;
uniform float cell;
uniform float3 tone;
uniform float soft;

// Smooth between the texels (a cubic B-spline of four taps), so no cell shows.
float3 water(float2 at) {
    float2 p = at / cell - 0.5;
    float2 i = floor(p);
    float2 f = p - i;
    float2 a = (1.0 - f) * (1.0 - f) * (1.0 - f) / 6.0;
    float2 b = (4.0 - 6.0 * f * f + 3.0 * f * f * f) / 6.0;
    float2 d = f * f * f / 6.0;
    float2 g0 = a + b;
    float2 g1 = 1.0 - g0;
    float2 h0 = i - 0.5 + b / g0;
    float2 h1 = i + 1.5 + d / g1;
    float3 v = (float3(field.eval(h0).rgb) * g0.x + float3(field.eval(float2(h1.x, h0.y)).rgb) * g1.x) * g0.y
        + (float3(field.eval(float2(h0.x, h1.y)).rgb) * g0.x + float3(field.eval(h1).rgb) * g1.x) * g1.y;
    return (v * 255.0 - 128.0) / 127.0;
}

half4 main(float2 at) {
    float3 w = water(at);
    float up = max(w.x, 0.0);
    float lit = max(dot(w.yz, float2(0.6, 0.8)), 0.0);
    // Low, spent water stays dark, so crossing remains don't blotch the pad.
    float body = up * smoothstep(0.0, 0.4, up) * mix(0.55, 0.95, soft);
    float glint = pow(min(lit * 1.7, 1.0), mix(2.6, 1.3, soft)) * mix(1.5, 0.35, soft);
    float light = 1.0 - exp(-1.4 * (body + glint));
    float shade = max(-w.x, 0.0) * 0.45;
    float3 c = mix(tone, float3(1.0), min(glint, 1.0) * 0.6 * (1.0 - soft));
    return half4(half3(c * light), half(light + shade * (1.0 - light)));
}
"""
