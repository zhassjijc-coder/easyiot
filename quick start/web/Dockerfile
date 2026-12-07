FROM nginx:stable-alpine
ENV EASYIOT_API_UPSTREAM=easyiot:8080 \
    EASYIOT_WEB_ROOT=/usr/share/nginx/html \
    NGINX_ENVSUBST_FILTER="^(EASYIOT_API_UPSTREAM|EASYIOT_WEB_ROOT)$"
COPY dist/ /usr/share/nginx/html/
COPY default.conf.template /etc/nginx/templates/default.conf.template
EXPOSE 80
