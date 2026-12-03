FROM eclipse-mosquitto:2.0.23-openssl@sha256:6a332cc7a8dbe011cbc076180cbb76b37c6f0f55809682ea08e7980ef0112ad9 AS compile
RUN apk add --no-cache build-base openssl-dev \
    && wget -q https://mosquitto.org/files/source/mosquitto-2.0.23.tar.gz -O /tmp/mosquitto.tar.gz \
    && echo 'dc815cbd9f27db2fa7fcb06390f7ec1d65b5300827f4c1c7402e62ce9cfd5660  /tmp/mosquitto.tar.gz' | sha256sum -c - \
    && mkdir /tmp/headers \
    && tar -xzf /tmp/mosquitto.tar.gz --strip-components=2 -C /tmp/headers mosquitto-2.0.23/include
COPY bench-auth.c /tmp/bench-auth.c
RUN cc -std=c11 -O2 -Wall -Wextra -Werror -fPIC -shared -fstack-protector-strong \
      -D_FORTIFY_SOURCE=2 -Wl,-z,relro,-z,now -I/tmp/headers \
      /tmp/bench-auth.c -o /tmp/bench-auth.so -lcrypto

FROM eclipse-mosquitto:2.0.23-openssl@sha256:6a332cc7a8dbe011cbc076180cbb76b37c6f0f55809682ea08e7980ef0112ad9
COPY --from=compile /tmp/bench-auth.so /usr/lib/blindcurve-bench-auth.so
COPY mosquitto.conf /mosquitto/config/blindcurve.conf
COPY healthcheck.sh /usr/local/bin/blindcurve-mqtt-health
USER 1883:1883
EXPOSE 8883/tcp
HEALTHCHECK --interval=5s --timeout=4s --start-period=5s --retries=8 \
    CMD ["/bin/sh", "/usr/local/bin/blindcurve-mqtt-health"]
ENTRYPOINT ["/usr/sbin/mosquitto"]
CMD ["-c", "/mosquitto/config/blindcurve.conf"]
