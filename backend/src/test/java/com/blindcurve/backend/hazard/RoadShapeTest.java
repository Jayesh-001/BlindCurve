package com.blindcurve.backend.hazard;

import java.util.List;

import com.blindcurve.backend.common.error.ApiFailure;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

class RoadShapeTest {
    @Test
    void stationsAndFootprintUseTheAndroidLocalFrame() {
        var road = RoadShape.fromWkt("LINESTRING(0 0,0.001 0,0.002 0)");
        assertThat(road.length()).isCloseTo(222.389853, within(0.00001));
        var section = RoadShape.fromWkt(road.footprint(50, 150));
        assertThat(section.length()).isCloseTo(100, within(0.00001));
        assertThat(section.vertices()).hasSize(3);
        assertThat(section.origin().longitude()).isBetween(0.0, 0.001);
    }

    @Test
    void rejectsAmbiguousOrOutOfFrameGeometry() {
        var origin = new RoadShape.Point(0.0, 0.0);
        assertThatThrownBy(() -> new RoadShape(List.of(origin, origin))).isInstanceOf(ApiFailure.class);
        assertThatThrownBy(() -> new RoadShape(List.of(origin, new RoadShape.Point(1.0, 0.0))))
                .isInstanceOf(ApiFailure.class);
        assertThatThrownBy(() -> RoadShape.fromWkt("LINESTRING(0 0,0.001 0)").footprint(-1, 50))
                .isInstanceOf(ApiFailure.class);
    }
}
