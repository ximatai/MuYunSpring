import type { RouteQueryValue, TextPresentation } from '@muyun/web-contracts';
import { AppError, platformErrorCodes, type ErrorTarget } from './errors';

export interface RequestContext {
  baseUrl?: string;
  token?: string;
  traceId?: string;
  credentials?: RequestCredentials;
  headers?: Record<string, string>;
  onAuthenticationRequired?: (error: AppError, token?: string) => boolean | void;
}

export interface HttpRequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  path: string;
  query?: Record<string, RouteQueryValue>;
  body?: unknown;
  responseType?: 'json' | 'blob';
  headers?: Record<string, string>;
  /** Cancels the underlying Fetch request, including a long-lived response stream. */
  signal?: AbortSignal;
}

export interface HttpClient {
  request<T>(options: HttpRequestOptions): Promise<T>;
}

/**
 * Narrows an existing client to one trusted request context without teaching
 * module clients about a particular page, menu, or business domain.
 */
export function withHttpHeaders(
  client: StreamingHttpClient,
  headers: Record<string, string | undefined> | (() => Record<string, string | undefined>),
  appliesTo?: (request: HttpRequestOptions) => boolean,
): StreamingHttpClient;
export function withHttpHeaders(
  client: HttpClient,
  headers: Record<string, string | undefined> | (() => Record<string, string | undefined>),
  appliesTo?: (request: HttpRequestOptions) => boolean,
): HttpClient;
export function withHttpHeaders(
  client: HttpClient,
  headers: Record<string, string | undefined> | (() => Record<string, string | undefined>),
  appliesTo?: (request: HttpRequestOptions) => boolean,
): HttpClient {
  const resolvedHeaders = () => {
    const source = typeof headers === 'function' ? headers() : headers;
    const normalized: Record<string, string> = {};
    for (const [key, value] of Object.entries(source)) {
      if (typeof value === 'string' && value.trim().length > 0) normalized[key] = value;
    }
    return normalized;
  };
  const controlledRequest = (options: HttpRequestOptions): HttpRequestOptions => {
    if (appliesTo && !appliesTo(options)) return options;
    const fixedHeaders = resolvedHeaders();
    if (Object.keys(fixedHeaders).length === 0) return options;
    const fixedHeaderNames = new Set(Object.keys(fixedHeaders).map((key) => key.toLowerCase()));
    // HTTP field names are case-insensitive. Remove every caller spelling before
    // appending the trusted value so Fetch (and custom transports) never receive
    // an ambiguous duplicate such as `x-muyun-menu-id` plus `X-MuYun-Menu-Id`.
    const callerHeaders = Object.fromEntries(
      Object.entries(options.headers ?? {}).filter(([key]) => !fixedHeaderNames.has(key.toLowerCase())),
    );
    return {
      ...options,
      headers: { ...callerHeaders, ...fixedHeaders },
    };
  };
  const wrapped: HttpClient = {
    request<T>(options: HttpRequestOptions) {
      return client.request<T>(controlledRequest(options));
    },
  };
  if (!isHttpStreamClient(client)) {
    return wrapped;
  }
  const streamingWrapped: StreamingHttpClient = {
    ...wrapped,
    stream(options: HttpRequestOptions) {
      return client.stream(controlledRequest(options));
    },
  };
  return streamingWrapped;
}

/**
 * Optional capability implemented by HTTP clients that can open a response body
 * as a stream. Keeping it separate preserves compatibility with application
 * supplied clients that only implement ordinary JSON requests.
 */
export interface HttpStreamClient {
  /** Opens an authenticated response stream without exposing transport credentials to consumers. */
  stream(options: HttpRequestOptions): Promise<ReadableStream<Uint8Array>>;
}

export type StreamingHttpClient = HttpClient & HttpStreamClient;

export function isHttpStreamClient(client: HttpClient): client is StreamingHttpClient {
  return typeof (client as Partial<HttpStreamClient>).stream === 'function';
}

export function createHttpClient(context: RequestContext = {}): StreamingHttpClient {
  return {
    async request<T>(options: HttpRequestOptions): Promise<T> {
      const response = await send(context, options);

      if (!response.ok) {
        return throwFailedResponse(context, response);
      }

      return (options.responseType === 'blob' ? await response.blob() : await responseBody(response)) as T;
    },
    async stream(options: HttpRequestOptions): Promise<ReadableStream<Uint8Array>> {
      // Streams accept SSE data and the standard JSON error envelope before streaming starts.
      // Callers may select another media type, for example for a file download.
      const response = await send(context, options, {
        Accept: headerValue(options.headers, 'accept') ?? 'text/event-stream, application/json',
      });

      if (!response.ok) {
        return throwFailedResponse(context, response);
      }
      if (!response.body) {
        throw new AppError('Response stream is unavailable', { code: platformErrorCodes.networkError });
      }
      return response.body;
    },
  };
}

async function send(
  context: RequestContext,
  options: HttpRequestOptions,
  headerOverrides?: Record<string, string>,
): Promise<Response> {
  try {
    return await fetch(urlOf(context.baseUrl, options), {
      method: options.method ?? 'GET',
      credentials: context.credentials,
      headers: { ...headersOf(context, options), ...headerOverrides },
      body: requestBody(options.body),
      signal: options.signal,
    });
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') throw error;
    throw new AppError('Network request failed', {
      code: platformErrorCodes.networkError,
      details: { cause: error instanceof Error ? error.message : String(error) },
    });
  }
}

async function throwFailedResponse(context: RequestContext, response: Response): Promise<never> {
  let error: AppError;
  try {
    error = await appErrorFromResponse(response);
  } catch (cause) {
    error = new AppError(`Request failed with status ${response.status}`, {
      code: platformErrorCodes.httpError,
      status: response.status,
      traceId: response.headers.get('X-MuYun-Trace-Id') ?? undefined,
      details: { cause: cause instanceof Error ? cause.message : String(cause) },
    });
  }
  notifyAuthenticationRequired(context, error);
  throw error;
}

function notifyAuthenticationRequired(context: RequestContext, error: AppError) {
  if (error.status !== 401 || error.code === platformErrorCodes.loginBadCredentials) {
    return;
  }
  error.globallyHandled = context.onAuthenticationRequired?.(error, context.token) === true;
}

function urlOf(baseUrl: string | undefined, options: HttpRequestOptions) {
  const base = baseUrl?.replace(/\/$/, '') ?? '';
  const path = options.path.startsWith('/') ? options.path : `/${options.path}`;
  const origin = typeof window === 'undefined' ? 'http://localhost' : window.location.origin;
  const url = new URL(`${base}${path}`, origin);
  Object.entries(options.query ?? {}).forEach(([key, value]) => {
    const values = Array.isArray(value) ? value : [value];
    for (const item of values) {
      if (item !== null && item !== undefined) {
        url.searchParams.append(key, String(item));
      }
    }
  });
  return url;
}

function headersOf(context: RequestContext, options: HttpRequestOptions) {
  const headers: Record<string, string> = {
    Accept: 'application/json',
    ...context.headers,
  };
  if (options.body !== undefined && !(options.body instanceof FormData || options.body instanceof Blob)) {
    headers['Content-Type'] = 'application/json';
  }
  if (context.token) {
    headers.Authorization = `Bearer ${context.token}`;
  }
  if (context.traceId) {
    headers['X-MuYun-Trace-Id'] = context.traceId;
  }
  Object.assign(headers, options.headers);
  return headers;
}

function headerValue(headers: Record<string, string> | undefined, name: string): string | undefined {
  return Object.entries(headers ?? {}).find(([key]) => key.toLowerCase() === name)?.[1];
}

/** Preserve multipart boundaries and bytes when a platform capability uploads browser files. */
function requestBody(body: unknown): BodyInit | undefined {
  if (body === undefined) return undefined;
  return body instanceof FormData || body instanceof Blob ? body : JSON.stringify(body);
}

async function appErrorFromResponse(response: Response) {
  const details = await responseBody(response);
  const actionMessage = actionMessageOf(details);
  const message =
    actionMessage?.text ?? messageOf(details) ?? `Request failed with status ${response.status}`;
  const code = actionMessage?.code ?? codeOf(details) ?? platformErrorCodes.httpError;
  return new AppError(message, {
    code,
    status: response.status,
    traceId: traceIdOf(details) ?? response.headers.get('X-MuYun-Trace-Id') ?? undefined,
    scope: recordField(details, 'scope'),
    targets: targetsOf(details),
    details: recordField(details, 'details') ?? (isRecord(details) ? details : undefined),
    messageArgs: recordField(details, 'messageArgs') ?? actionMessage?.messageArgs,
    actionMessage,
    messageText: messageTextOf(details),
  });
}

function messageTextOf(details: unknown): TextPresentation | undefined {
  if (!isRecord(details) || !isRecord(details.messageText)) return undefined;
  const text = details.messageText;
  if (!isRecord(text.source) || !isRecord(text.languages)) return undefined;
  const source = text.source;
  if (
    (source.sourceKind !== 'CODE' && source.sourceKind !== 'CONFIG') ||
    typeof source.sourceId !== 'string' ||
    typeof source.sourceVersion !== 'string' ||
    typeof source.originalText !== 'string'
  )
    return undefined;
  if (
    !Object.values(text.languages).every(
      (resolution) =>
        isRecord(resolution) &&
        typeof resolution.text === 'string' &&
        typeof resolution.requestedTag === 'string' &&
        typeof resolution.missing === 'boolean' &&
        typeof resolution.fallback === 'boolean',
    )
  )
    return undefined;
  return text as unknown as TextPresentation;
}

async function responseBody(response: Response) {
  if (response.status === 204) {
    return undefined;
  }
  const text = await response.text();
  if (!text) {
    return undefined;
  }
  const contentType = response.headers.get('content-type') ?? '';
  if (contentType.includes('application/json')) {
    return JSON.parse(text) as unknown;
  }
  return text;
}

function messageOf(details: unknown) {
  return objectField(details, 'message');
}

function codeOf(details: unknown) {
  return objectField(details, 'code');
}

function traceIdOf(details: unknown) {
  return objectField(details, 'traceId');
}

function actionMessageOf(details: unknown) {
  if (!isRecord(details) || !isRecord(details.actionMessage)) {
    return undefined;
  }
  const text = objectField(details.actionMessage, 'text');
  if (!text) {
    return undefined;
  }
  const code = objectField(details.actionMessage, 'code');
  const type = objectField(details.actionMessage, 'type');
  const messageArgs = recordField(details.actionMessage, 'messageArgs');
  return {
    text,
    code,
    type,
    ...(messageArgs ? { messageArgs } : {}),
  };
}

function targetsOf(details: unknown): ErrorTarget[] {
  if (!isRecord(details) || !Array.isArray(details.targets)) {
    return [];
  }
  return details.targets.filter(isRecord) as ErrorTarget[];
}

function recordField(value: unknown, key: string) {
  if (!isRecord(value) || !isRecord(value[key])) {
    return undefined;
  }
  return value[key] as Record<string, unknown>;
}

function objectField(value: unknown, key: string) {
  if (!isRecord(value) || !(key in value)) {
    return undefined;
  }
  const field = value[key];
  return typeof field === 'string' ? field : undefined;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return !!value && typeof value === 'object' && !Array.isArray(value);
}
