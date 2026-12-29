/*
 * Copyright 2026 OpenPDF
 *
 * Licensed under the LGPL 2.1 or MPL 2.0.
 */
package org.openpdf.text.pdf;

import java.util.Arrays;

/**
 * Follows a path of lines and cubic Bézier curves with relative coordinates and calculates its bounding box.
 */
final class ContourBounds {

    private static final double MAX_COORDINATE = 1_000_000;

    private double x;
    private double y;
    private double minX = Double.POSITIVE_INFINITY;
    private double minY = Double.POSITIVE_INFINITY;
    private double maxX = Double.NEGATIVE_INFINITY;
    private double maxY = Double.NEGATIVE_INFINITY;

    /**
     * @return the box as [llx, lly, urx, ury], or <code>null</code> if nothing was drawn or a coordinate is out of
     * range
     */
    double[] toArray() {
        boolean drawn = minX <= maxX && minY <= maxY;
        boolean inRange = Math.min(minX, minY) >= -MAX_COORDINATE && Math.max(maxX, maxY) <= MAX_COORDINATE;
        return drawn && inRange ? new double[]{minX, minY, maxX, maxY} : null;
    }

    void move(double dx, double dy) {
        x += dx;
        y += dy;
    }

    void line(double dx, double dy) {
        include(x, y);
        move(dx, dy);
        include(x, y);
    }

    void curve(double dx1, double dy1, double dx2, double dy2, double dx3, double dy3) {
        double x1 = x + dx1;
        double y1 = y + dy1;
        double x2 = x1 + dx2;
        double y2 = y1 + dy2;
        double x3 = x2 + dx3;
        double y3 = y2 + dy3;
        include(x, y);
        include(x3, y3);
        if (Math.min(x1, x2) < minX || Math.max(x1, x2) > maxX) {
            for (double t : extrema(x, x1, x2, x3)) {
                include(pointAt(t, x, x1, x2, x3), y3);
            }
        }
        if (Math.min(y1, y2) < minY || Math.max(y1, y2) > maxY) {
            for (double t : extrema(y, y1, y2, y3)) {
                include(x3, pointAt(t, y, y1, y2, y3));
            }
        }
        x = x3;
        y = y3;
    }

    /**
     * The parameters between 0 and 1 where the derivative of a curve is zero in one dimension.
     */
    private static double[] extrema(double p0, double p1, double p2, double p3) {
        double a = p3 - 3 * p2 + 3 * p1 - p0;
        double b = 2 * (p2 - 2 * p1 + p0);
        double c = p1 - p0;
        double[] roots;
        if (Math.abs(a) < 1e-9) {
            roots = new double[]{-c / b};
        } else {
            double root = Math.sqrt(b * b - 4 * a * c);
            roots = new double[]{(-b + root) / (2 * a), (-b - root) / (2 * a)};
        }
        // also drops NaN, for a curve without extrema
        return Arrays.stream(roots).filter(t -> t > 0 && t < 1).toArray();
    }

    private static double pointAt(double t, double p0, double p1, double p2, double p3) {
        double u = 1 - t;
        return u * u * u * p0 + 3 * u * u * t * p1 + 3 * u * t * t * p2 + t * t * t * p3;
    }

    private void include(double px, double py) {
        minX = Math.min(minX, px);
        minY = Math.min(minY, py);
        maxX = Math.max(maxX, px);
        maxY = Math.max(maxY, py);
    }
}
