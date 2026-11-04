FROM node:22-alpine
WORKDIR /app
COPY backend/package.json ./
COPY backend/src ./src
COPY backend/public ./public
COPY shared/default-config.json ./shared/default-config.json
ENV DATA_DIR=/data PORT=8088
RUN mkdir /data && chown node:node /data
USER node
VOLUME /data
EXPOSE 8088
CMD ["node", "src/server.js"]
