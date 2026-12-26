{{- /*
Licensed to the Apache Software Foundation (ASF) under one or more
contributor license agreements.  See the NOTICE file distributed with
this work for additional information regarding copyright ownership.
The ASF licenses this file to You under the Apache License, Version 2.0
(the "License"); you may not use this file except in compliance with
the License.  You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
*/ -}}

{{- define "solr-mcp.name" -}}
{{- .Chart.Name | trunc 63 | trimSuffix "-" -}}
{{- end -}}

{{- define "solr-mcp.fullname" -}}
{{- if contains .Chart.Name .Release.Name -}}
{{- .Release.Name | trunc 63 | trimSuffix "-" -}}
{{- else -}}
{{- printf "%s-%s" .Release.Name .Chart.Name | trunc 63 | trimSuffix "-" -}}
{{- end -}}
{{- end -}}

{{- define "solr-mcp.selectorLabels" -}}
app.kubernetes.io/name: {{ include "solr-mcp.name" . }}
app.kubernetes.io/instance: {{ .Release.Name }}
{{- end -}}

{{- define "solr-mcp.labels" -}}
helm.sh/chart: {{ printf "%s-%s" .Chart.Name .Chart.Version | replace "+" "_" | trunc 63 | trimSuffix "-" }}
{{ include "solr-mcp.selectorLabels" . }}
app.kubernetes.io/version: {{ .Chart.AppVersion | quote }}
app.kubernetes.io/managed-by: {{ .Release.Service }}
{{- end -}}

{{- define "solr-mcp.serviceAccountName" -}}
{{- if .Values.serviceAccount.create -}}
{{- include "solr-mcp.fullname" . -}}
{{- else -}}
default
{{- end -}}
{{- end -}}

{{- define "solr-mcp.imageTag" -}}
{{- .Values.image.tag | default .Chart.AppVersion -}}
{{- end -}}

{{- define "solr-mcp.solrNamespace" -}}
{{- .Values.solrCloud.namespace | default .Release.Namespace -}}
{{- end -}}

{{- define "solr-mcp.solrUrl" -}}
{{- if .Values.solr.url -}}
{{- .Values.solr.url -}}
{{- else -}}
{{- printf "http://%s-solrcloud-common.%s:%d/solr/" .Values.solrCloud.name (include "solr-mcp.solrNamespace" .) (int .Values.solrCloud.commonServicePort) -}}
{{- end -}}
{{- end -}}

{{- define "solr-mcp.authSecretName" -}}
{{- .Values.auth.secretName | default (printf "%s-solrcloud-security-bootstrap" .Values.solrCloud.name) -}}
{{- end -}}

{{- define "solr-mcp.authPasswordKey" -}}
{{- .Values.auth.passwordKey | default .Values.auth.username -}}
{{- end -}}

{{- /* Rejects value combinations that would render and then fail in the cluster. */ -}}
{{- define "solr-mcp.validate" -}}
{{- if and (not .Values.solr.url) (not .Values.solrCloud.name) -}}
{{- fail "Set solrCloud.name, or solr.url for a Solr that the operator does not manage." -}}
{{- end -}}
{{- if and .Values.auth.enabled (not .Values.auth.secretName) (not .Values.solrCloud.name) -}}
{{- fail "Set auth.secretName, or auth.enabled=false: without solrCloud.name there is no bootstrap secret to default to." -}}
{{- end -}}
{{- $tag := include "solr-mcp.imageTag" . -}}
{{- if contains "native-stdio" $tag -}}
{{- fail "The native-stdio image has no HTTP transport. Use a JVM or native-http image." -}}
{{- end -}}
{{- if and (contains "native" $tag) (not .Values.mcp.security.enabled) -}}
{{- fail "The native-http image ignores mcp.security.enabled=false and would deny every tool call. Enable security or use the JVM image." -}}
{{- end -}}
{{- end -}}
