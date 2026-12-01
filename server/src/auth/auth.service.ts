import { HttpStatus, Injectable } from '@nestjs/common';
import { JwtService } from '@nestjs/jwt';
import { applicationDefault, getApps, initializeApp } from 'firebase-admin/app';
import { getAuth } from 'firebase-admin/auth';
import type { Auth, DecodedIdToken } from 'firebase-admin/auth';
import { ApiHttpException } from '../common/http/api-exception.filter';
import type { GoogleTokenExchangeData } from './auth.dto';

const firebaseAppName = 'bloom-auth';
const defaultAccessTokenLifetimeSeconds = 900;
const invalidFirebaseTokenCodes = new Set([
  'auth/argument-error', 'auth/invalid-argument', 'auth/invalid-id-token',
  'auth/id-token-revoked', 'auth/user-disabled', 'auth/user-not-found',
]);

function invalidFirebaseToken() {
  return new ApiHttpException(HttpStatus.UNAUTHORIZED, {
    code: 'INVALID_FIREBASE_TOKEN', message: '로그인 정보를 확인해 주세요.',
  });
}

function authUnavailable() {
  return new ApiHttpException(HttpStatus.SERVICE_UNAVAILABLE, {
    code: 'SERVICE_UNAVAILABLE', message: '로그인 서비스를 일시적으로 사용할 수 없습니다.',
  });
}

@Injectable()
export class AuthService {
  private firebaseAuth?: Auth;

  constructor(private readonly jwt: JwtService) {}

  async exchangeGoogleToken(authorization?: string): Promise<GoogleTokenExchangeData> {
    const header = authorization?.trim();
    if (!header || /^Bearer$/i.test(header)) {
      throw new ApiHttpException(HttpStatus.UNAUTHORIZED, {
        code: 'AUTH_REQUIRED', message: '로그인이 필요합니다.',
      });
    }
    const firebaseIdToken = /^Bearer[ \t]+([A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+)$/i.exec(header)?.[1];
    if (!firebaseIdToken) throw invalidFirebaseToken();

    const decoded = await this.verifyFirebaseIdToken(firebaseIdToken);
    if (decoded.firebase?.sign_in_provider !== 'google.com') {
      throw new ApiHttpException(HttpStatus.FORBIDDEN, {
        code: 'GOOGLE_SIGN_IN_REQUIRED', message: 'Google 계정으로 로그인해 주세요.',
      });
    }

    const secret = process.env.JWT_ACCESS_SECRET?.trim();
    const lifetime = process.env.JWT_ACCESS_EXPIRES_IN?.trim() || String(defaultAccessTokenLifetimeSeconds);
    const expiresIn = Number(/^(\d+)s?$/.exec(lifetime)?.[1]);
    const iat = Math.floor(Date.now() / 1000);
    const expiresAt = new Date((iat + expiresIn) * 1000);
    if (!secret || Buffer.byteLength(secret) < 32 || !Number.isSafeInteger(expiresIn) ||
        expiresIn <= 0 || !Number.isFinite(expiresAt.getTime())) {
      throw authUnavailable();
    }

    const accessToken = await this.jwt.signAsync({ sub: decoded.uid, iat }, {
      secret, algorithm: 'HS256', issuer: 'bloom-auth', audience: 'bloom-api', expiresIn,
    });
    return { accessToken, tokenType: 'Bearer', expiresIn, accessTokenExpiresAt: expiresAt.toISOString() };
  }

  private async verifyFirebaseIdToken(token: string): Promise<DecodedIdToken> {
    try {
      if (!this.firebaseAuth) {
        const app = getApps().find(({ name }) => name === firebaseAppName) ?? initializeApp({
          credential: applicationDefault(),
          projectId: process.env.FIREBASE_PROJECT_ID?.trim() || undefined,
        }, firebaseAppName);
        this.firebaseAuth = getAuth(app);
      }
      return await this.firebaseAuth.verifyIdToken(token, true);
    } catch (error) {
      const code = error && typeof error === 'object' && 'code' in error ? error.code : undefined;
      if (code === 'auth/id-token-expired') {
        throw new ApiHttpException(HttpStatus.UNAUTHORIZED, {
          code: 'FIREBASE_TOKEN_EXPIRED', message: '로그인 정보가 만료되었습니다.',
        });
      }
      if (typeof code === 'string' && invalidFirebaseTokenCodes.has(code)) throw invalidFirebaseToken();
      throw authUnavailable();
    }
  }
}
