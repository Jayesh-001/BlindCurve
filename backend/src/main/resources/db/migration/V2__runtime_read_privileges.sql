-- No write privileges and no access to report, zone or Flyway history records.
GRANT USAGE ON SCHEMA blindcurve TO blindcurve_app;
GRANT SELECT ON blindcurve.road_geometry_versions TO blindcurve_app;
