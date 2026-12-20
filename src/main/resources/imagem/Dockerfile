# Recognitor: a imagem dos utilitários, montada no recognitor atualizar com a última versão de cada um.
FROM eclipse-temurin:25-jdk

ARG MAVEN_VERSAO=3.9.12
ENV PIPX_HOME=/opt/pipx PIPX_BIN_DIR=/usr/local/bin MAVEN_HOME=/opt/maven TRIVY_CACHE_DIR=/opt/trivy-cache
ENV PATH=/opt/maven/bin:$PATH

RUN apt-get update \
 && apt-get install -y --no-install-recommends git python3 pipx curl jq unzip ca-certificates \
 && rm -rf /var/lib/apt/lists/* \
 && curl -fsSL "https://archive.apache.org/dist/maven/maven-3/${MAVEN_VERSAO}/binaries/apache-maven-${MAVEN_VERSAO}-bin.tar.gz" \
    | tar -xz -C /opt && mv "/opt/apache-maven-${MAVEN_VERSAO}" /opt/maven

COPY instalar-utilitarios.sh checkstyle-recognitor.py settings-offline.xml trivy-secret.yaml /opt/recognitor/
RUN bash /opt/recognitor/instalar-utilitarios.sh

# Nunca roda como root: o lançador ainda troca para o usuário do dono (--user), mas a imagem já nasce sem root.
RUN useradd --system --uid 10001 --create-home --home-dir /home/recognitor recognitor
USER recognitor
WORKDIR /trabalho
ENTRYPOINT ["java", "-jar", "/opt/recognitor/recognitor.jar"]

# A imagem roda uma revisão e termina; não é um serviço, então não há o que checar de saúde.
HEALTHCHECK NONE
