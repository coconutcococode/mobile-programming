import { createParamDecorator, Injectable } from '@nestjs/common';
import type { CanActivate, ExecutionContext } from '@nestjs/common';
import type { IncomingMessage } from 'node:http';
import { AuthService } from './auth.service';

interface AuthenticatedRequest extends IncomingMessage {
  firebaseUid: string;
}

@Injectable()
export class BloomAccessGuard implements CanActivate {
  constructor(private readonly auth: AuthService) {}

  async canActivate(context: ExecutionContext): Promise<boolean> {
    const request = context.switchToHttp().getRequest<AuthenticatedRequest>();
    request.firebaseUid = await this.auth.verifyAccessToken(request.headers.authorization);
    return true;
  }
}

export const CurrentFirebaseUid = createParamDecorator(
  (_data: unknown, context: ExecutionContext): string =>
    context.switchToHttp().getRequest<AuthenticatedRequest>().firebaseUid,
);
