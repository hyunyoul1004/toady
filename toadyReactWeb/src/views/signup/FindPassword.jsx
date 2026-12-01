/**
 * @file FindPassword.jsx
 * @description 비밀번호 재설정 창의 내용. 두 단계로 진행한다.
 *   1단계: 이메일 입력 → authApi.requestPasswordReset이 인증코드 메일을 보낸다.
 *   2단계: 메일의 인증코드 + 새 비밀번호 입력 → authApi.confirmPasswordChange로 바꾼다. 성공하면 잠시 뒤 로그인 창으로 넘어간다.
 *
 * - 사용처: components/layout/MainLayout.jsx의 공통 팝업(layout 층 'password') 안. 팝업은 useHistoryOverlay로 히스토리 한 단계라 뒤로가기로 닫힌다.
 * - 가입 여부를 드러내지 않도록 서버는 없는 이메일에도 같은 성공 문구를 돌려준다. 재요청 대기 시간(4분)도 서버가 정한다.
 * - props: open(창이 열려 있는지), handleCloseModal, handleOpenLogin
 */
import React, { useState, useRef, useEffect } from 'react';
import Box from '@mui/material/Box';
import Typography from '@mui/material/Typography';
import TextField from '@mui/material/TextField';
import Button from '@mui/material/Button';
import Alert from '@mui/material/Alert';
import CircularProgress from '@mui/material/CircularProgress';
import InputAdornment from '@mui/material/InputAdornment';
import IconButton from '@mui/material/IconButton';
import MailOutlineIcon from '@mui/icons-material/MailOutline';
import LockOutlinedIcon from '@mui/icons-material/LockOutlined';
import KeyIcon from '@mui/icons-material/Key';
import Visibility from '@mui/icons-material/Visibility';
import VisibilityOff from '@mui/icons-material/VisibilityOff';
import ArrowBackIcon from '@mui/icons-material/ArrowBack';

import { authApi } from '@/features/auth/api/authApi';
import { isEmail } from '@/utils/text.util';
import { PASSWORD_RULE_TEXT, normalizeEmail, passwordProblem, resendWaitLeft } from '@/features/auth/passwordRule';

export const FindPassword = props => {
  // 01: 이메일 입력 단계, 02: 인증코드 및 새 비밀번호 입력 단계
  const [step, setStep] = useState('01');
  const [userEmail, setUserEmail] = useState('');
  const [inputData, setInputData] = useState({
    certifyCode: '',
    userPassword: '',
    userPasswordConfirm: '',
  });

  const [showPassword, setShowPassword] = useState(false);
  // 칸별 오류 문구. 키가 있으면 그 칸이 빨갛게 표시된다(예: { userEmailMsg: '…' }).
  const [validationInfo, setValidationInfo] = useState({});
  const [isLoading, setIsLoading] = useState(false);
  const [statusMessage, setStatusMessage] = useState(null);
  // changed: 비밀번호를 바꾼 뒤 로그인 창으로 넘어가기 전까지 버튼을 다시 누르지 못하게 한다(같은 코드로 두 번 보내지 않게).
  const [changed, setChanged] = useState(false);
  // sent: 마지막으로 인증코드를 보낸 이메일과 시각({ email, at }). '이메일 다시 입력하기'로 돌아와도
  // 같은 이메일이면 4분 동안 다시 받기를 막고 남은 시간을 보여 준다. 오타를 고친 다른 이메일은 바로 받을 수 있다.
  const [sent, setSent] = useState(null);
  const [now, setNow] = useState(() => Date.now());
  const waitLeft = resendWaitLeft(sent, userEmail, now);
  // 대기 중일 때만 1초마다 남은 시간을 새로 그린다.
  useEffect(() => {
    if (!waitLeft) return undefined;
    const timer = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(timer);
  }, [waitLeft > 0]); // eslint-disable-line react-hooks/exhaustive-deps
  const waitSeconds = Math.ceil(waitLeft / 1000);
  const waitText = `${Math.floor(waitSeconds / 60)}:${String(waitSeconds % 60).padStart(2, '0')}`;

  const emailRef = useRef(null);
  const codeRef = useRef(null);
  const pwRef = useRef(null);
  const pwConfirmRef = useRef(null);
  // 성공 후 로그인 창으로 넘어가는 타이머 id. 화면과 무관한 값이라 state가 아닌 ref에 둔다.
  const loginTimerRef = useRef(null);

  // 창을 닫거나(뒤로가기 포함) 화면이 사라지면 예약된 로그인 전환을 취소한다.
  useEffect(() => {
    if (props.open === false) {
      clearTimeout(loginTimerRef.current);
      loginTimerRef.current = null;
    }
  }, [props.open]);
  // 의존성 [props.open]: 창 열림 값이 바뀔 때마다 위 effect가 다시 돈다.
  // 아래는 빈 배열 + 정리 함수라서 컴포넌트가 사라질 때 한 번 타이머를 지운다.
  useEffect(() => () => clearTimeout(loginTimerRef.current), []);

  // 1단계: 인증코드 전송 요청
  const handleRequestCertify = async e => {
    e.preventDefault();
    if (isLoading || waitLeft > 0) return;
    if (!userEmail) {
      setValidationInfo({ userEmailMsg: '이메일을 입력해 주세요.' });
      emailRef.current?.focus();
      return;
    }
    if (!isEmail(userEmail)) {
      setValidationInfo({ userEmailMsg: '올바른 이메일 형식을 입력해 주세요.' });
      emailRef.current?.focus();
      return;
    }

    try {
      setIsLoading(true);
      setStatusMessage(null);
      const res = await authApi.requestPasswordReset({ userEmail });

      if (res?.resultCode === 'SUCCESS') {
        setStatusMessage({
          severity: 'success',
          text:
            res?.resultMessage ||
            '가입된 이메일이면 인증코드를 보냈습니다. 메일이 오지 않으면 스팸함을 확인하고 4분 뒤 다시 요청해 주세요.',
        });
        const at = Date.now();
        setSent({ email: normalizeEmail(userEmail), at });
        setNow(at);
        setStep('02');
      } else {
        setStatusMessage({ severity: 'error', text: res?.resultMessage || '인증코드 발송에 실패했습니다.' });
      }
    } catch (err) {
      setStatusMessage({ severity: 'error', text: err.message || '요청 중 오류가 발생했습니다.' });
    } finally {
      setIsLoading(false);
    }
  };

  // 2단계: 인증코드 검증 및 비밀번호 변경
  const handlePasswordChange = async e => {
    e.preventDefault();
    if (isLoading || changed) return;
    const { certifyCode, userPassword, userPasswordConfirm } = inputData;

    if (!certifyCode) {
      setValidationInfo({ certifyCodeMsg: '인증코드를 입력해 주세요.' });
      codeRef.current?.focus();
      return;
    }
    // 서버와 같은 규칙(영문 + 숫자 또는 특수문자, 6자 이상)으로 미리 확인한다.
    const passwordMsg = userPassword ? passwordProblem(userPassword) : '변경할 비밀번호를 입력해 주세요.';
    if (passwordMsg) {
      setValidationInfo({ userPasswordMsg: passwordMsg });
      pwRef.current?.focus();
      return;
    }
    if (!userPasswordConfirm) {
      setValidationInfo({ userPasswordConfirmMsg: '비밀번호 확인을 입력해 주세요.' });
      pwConfirmRef.current?.focus();
      return;
    }
    if (userPassword !== userPasswordConfirm) {
      setValidationInfo({ userPasswordConfirmMsg: '비밀번호가 일치하지 않습니다.' });
      pwConfirmRef.current?.focus();
      return;
    }

    try {
      setIsLoading(true);
      setStatusMessage(null);
      const res = await authApi.confirmPasswordChange({
        userEmail,
        // 메일에서 복사할 때 섞이는 공백·줄바꿈·하이픈을 빼고 대문자로 맞춘다(코드는 영문 대문자·숫자).
        certifyCode: String(certifyCode || '')
          .replace(/[\s-]/g, '')
          .toUpperCase(),
        userPassword,
        userPasswordConfirm,
      });

      if (res?.resultCode === 'SUCCESS') {
        setStatusMessage({
          severity: 'success',
          text: '비밀번호가 성공적으로 변경되었습니다. 변경된 비밀번호로 로그인해 주세요.',
        });
        setChanged(true);
        // 안내를 잠시 보여준 뒤 같은 'layout' 레이어를 로그인으로 교체한다(닫기 후 열기는 비동기 이동이 겹쳐 로그인 창이 사라짐).
        clearTimeout(loginTimerRef.current);
        loginTimerRef.current = setTimeout(() => {
          loginTimerRef.current = null;
          props.handleOpenLogin?.();
        }, 1500);
      } else {
        setStatusMessage({ severity: 'error', text: res?.resultMessage || '비밀번호 변경에 실패했습니다.' });
      }
    } catch (err) {
      setStatusMessage({ severity: 'error', text: err.message || '요청 중 오류가 발생했습니다.' });
    } finally {
      setIsLoading(false);
    }
  };

  return (
    <Box sx={{ width: '100%', display: 'flex', flexDirection: 'column' }}>
      {/* 1. 상단 브랜드 헤더 */}
      <Box sx={{ textAlign: 'center', mb: 3 }}>
        <Box
          component="img"
          alt="TOADY Logo"
          src="/brand/toady-symbol.png"
          sx={{
            width: 52,
            height: 52,
            borderRadius: 2.5,
            p: 0.5,
            bgcolor: '#eff6ff',
            boxShadow: '0 2px 8px rgba(37, 99, 235, 0.1)',
            mb: 1.2,
          }}
        />
        <Typography
          variant="h5"
          sx={{
            fontWeight: 800,
            color: '#0f172a',
            fontSize: '1.35rem',
            letterSpacing: '-0.02em',
            mb: 0.5,
          }}
        >
          비밀번호 재설정
        </Typography>
        <Typography variant="body2" sx={{ color: '#64748b', fontSize: '0.85rem' }}>
          {step === '01'
            ? '가입하신 이메일로 인증코드를 보내드립니다.'
            : '수신된 인증코드와 새 비밀번호를 입력해 주세요.'}
        </Typography>
      </Box>

      {/* 상태 알림 메시지 */}
      {statusMessage && (
        <Alert severity={statusMessage.severity} sx={{ mb: 2, borderRadius: 2, fontSize: '0.82rem' }}>
          {statusMessage.text}
        </Alert>
      )}

      {/* 2. 1단계: 이메일 입력 폼 (step 값에 따라 두 폼 중 하나만 그린다) */}
      {step === '01' ? (
        <Box component="form" onSubmit={handleRequestCertify} noValidate>
          <Box sx={{ mb: 2 }}>
            <Typography
              component="label"
              htmlFor="reset-email"
              sx={{ display: 'block', fontSize: '0.8rem', fontWeight: 700, color: '#334155', mb: 0.5 }}
            >
              이메일 아이디
            </Typography>
            <TextField
              required
              fullWidth
              id="reset-email"
              autoComplete="username"
              inputProps={{ inputMode: 'email', autoCapitalize: 'none', spellCheck: false }}
              placeholder="가입 시 등록한 이메일"
              value={userEmail}
              onChange={e => {
                setUserEmail(e.target.value);
                setNow(Date.now());
                setValidationInfo({});
              }}
              inputRef={emailRef}
              error={Boolean(validationInfo.userEmailMsg)}
              helperText={validationInfo.userEmailMsg}
              InputProps={{
                startAdornment: (
                  <InputAdornment position="start">
                    <MailOutlineIcon sx={{ color: '#94a3b8', fontSize: '1.2rem' }} />
                  </InputAdornment>
                ),
              }}
              sx={{
                '& .MuiOutlinedInput-root': {
                  bgcolor: '#f8fafc',
                  borderRadius: 2,
                  fontSize: '0.9rem',
                  '& fieldset': { borderColor: '#e2e8f0' },
                  '&:hover fieldset': { borderColor: '#cbd5e1' },
                  '&.Mui-focused': { bgcolor: '#fff', '& fieldset': { borderColor: '#2563eb' } },
                },
              }}
            />
          </Box>

          <Button
            type="submit"
            fullWidth
            variant="contained"
            disabled={isLoading || waitLeft > 0}
            sx={{
              mt: 2,
              mb: 2.5,
              py: 1.4,
              fontWeight: 800,
              fontSize: '0.95rem',
              borderRadius: 2,
              bgcolor: '#2563eb',
              boxShadow: '0 4px 14px rgba(37, 99, 235, 0.28)',
              '&:hover': { bgcolor: '#1d4ed8' },
            }}
          >
            {isLoading ? (
              <CircularProgress size={24} color="inherit" />
            ) : waitLeft > 0 ? (
              `${waitText} 뒤에 다시 받을 수 있어요`
            ) : (
              '인증코드 받기'
            )}
          </Button>

          <Box sx={{ textAlign: 'center', pt: 1, borderTop: '1px solid #f1f5f9' }}>
            <Button
              variant="text"
              startIcon={<ArrowBackIcon fontSize="small" />}
              onClick={() => {
                props.handleOpenLogin?.();
              }}
              sx={{
                fontWeight: 700,
                color: '#64748b',
                fontSize: '0.82rem',
                '&:hover': { color: '#0f172a', bgcolor: 'transparent' },
              }}
            >
              로그인 화면으로 돌아가기
            </Button>
          </Box>
        </Box>
      ) : (
        /* 3. 2단계: 인증코드 및 새 비밀번호 입력 폼 */
        <Box component="form" onSubmit={handlePasswordChange} noValidate>
          <Box sx={{ mb: 1.8 }}>
            <Typography
              component="label"
              htmlFor="reset-code"
              sx={{ display: 'block', fontSize: '0.8rem', fontWeight: 700, color: '#334155', mb: 0.5 }}
            >
              인증코드 (이메일 수신)
            </Typography>
            <TextField
              required
              fullWidth
              id="reset-code"
              autoComplete="one-time-code"
              inputProps={{ autoCapitalize: 'characters', spellCheck: false }}
              placeholder="메일로 받은 인증코드 붙여넣기"
              value={inputData.certifyCode}
              onChange={e => setInputData(prev => ({ ...prev, certifyCode: e.target.value }))}
              inputRef={codeRef}
              error={Boolean(validationInfo.certifyCodeMsg)}
              helperText={validationInfo.certifyCodeMsg}
              InputProps={{
                startAdornment: (
                  <InputAdornment position="start">
                    <KeyIcon sx={{ color: '#94a3b8', fontSize: '1.2rem' }} />
                  </InputAdornment>
                ),
              }}
              sx={{
                '& .MuiOutlinedInput-root': {
                  bgcolor: '#f8fafc',
                  borderRadius: 2,
                  fontSize: '0.9rem',
                  '& fieldset': { borderColor: '#e2e8f0' },
                  '&.Mui-focused': { bgcolor: '#fff', '& fieldset': { borderColor: '#2563eb' } },
                },
              }}
            />
          </Box>

          <Box sx={{ mb: 1.8 }}>
            <Typography
              component="label"
              htmlFor="reset-password"
              sx={{ display: 'block', fontSize: '0.8rem', fontWeight: 700, color: '#334155', mb: 0.5 }}
            >
              새 비밀번호
            </Typography>
            <TextField
              required
              fullWidth
              type={showPassword ? 'text' : 'password'}
              id="reset-password"
              autoComplete="new-password"
              placeholder={PASSWORD_RULE_TEXT}
              value={inputData.userPassword}
              onChange={e => setInputData(prev => ({ ...prev, userPassword: e.target.value }))}
              inputRef={pwRef}
              error={Boolean(validationInfo.userPasswordMsg)}
              helperText={validationInfo.userPasswordMsg || PASSWORD_RULE_TEXT}
              InputProps={{
                startAdornment: (
                  <InputAdornment position="start">
                    <LockOutlinedIcon sx={{ color: '#94a3b8', fontSize: '1.2rem' }} />
                  </InputAdornment>
                ),
                endAdornment: (
                  <InputAdornment position="end">
                    <IconButton
                      aria-label={showPassword ? '비밀번호 숨기기' : '비밀번호 보기'}
                      onClick={() => setShowPassword(prev => !prev)}
                      edge="end"
                      size="small"
                    >
                      {showPassword ? <VisibilityOff fontSize="small" /> : <Visibility fontSize="small" />}
                    </IconButton>
                  </InputAdornment>
                ),
              }}
              sx={{
                '& .MuiOutlinedInput-root': {
                  bgcolor: '#f8fafc',
                  borderRadius: 2,
                  fontSize: '0.9rem',
                  '& fieldset': { borderColor: '#e2e8f0' },
                  '&.Mui-focused': { bgcolor: '#fff', '& fieldset': { borderColor: '#2563eb' } },
                },
              }}
            />
          </Box>

          <Box sx={{ mb: 2 }}>
            <Typography
              component="label"
              htmlFor="reset-password-confirm"
              sx={{ display: 'block', fontSize: '0.8rem', fontWeight: 700, color: '#334155', mb: 0.5 }}
            >
              새 비밀번호 확인
            </Typography>
            <TextField
              required
              fullWidth
              type={showPassword ? 'text' : 'password'}
              id="reset-password-confirm"
              autoComplete="new-password"
              placeholder="새 비밀번호 확인"
              value={inputData.userPasswordConfirm}
              onChange={e => setInputData(prev => ({ ...prev, userPasswordConfirm: e.target.value }))}
              inputRef={pwConfirmRef}
              error={Boolean(validationInfo.userPasswordConfirmMsg)}
              helperText={validationInfo.userPasswordConfirmMsg}
              InputProps={{
                startAdornment: (
                  <InputAdornment position="start">
                    <LockOutlinedIcon sx={{ color: '#94a3b8', fontSize: '1.2rem' }} />
                  </InputAdornment>
                ),
              }}
              sx={{
                '& .MuiOutlinedInput-root': {
                  bgcolor: '#f8fafc',
                  borderRadius: 2,
                  fontSize: '0.9rem',
                  '& fieldset': { borderColor: '#e2e8f0' },
                  '&.Mui-focused': { bgcolor: '#fff', '& fieldset': { borderColor: '#2563eb' } },
                },
              }}
            />
          </Box>

          <Button
            type="submit"
            fullWidth
            variant="contained"
            disabled={isLoading || changed}
            sx={{
              mt: 2,
              mb: 2,
              py: 1.4,
              fontWeight: 800,
              fontSize: '0.95rem',
              borderRadius: 2,
              bgcolor: '#2563eb',
              boxShadow: '0 4px 14px rgba(37, 99, 235, 0.28)',
              '&:hover': { bgcolor: '#1d4ed8' },
            }}
          >
            {isLoading ? (
              <CircularProgress size={24} color="inherit" />
            ) : changed ? (
              '변경했어요 · 로그인 창으로 이동 중'
            ) : (
              '비밀번호 변경 완료'
            )}
          </Button>

          <Box sx={{ textAlign: 'center' }}>
            <Button
              variant="text"
              disabled={isLoading || changed}
              onClick={() => {
                setStep('01');
                setStatusMessage(null);
                setValidationInfo({});
              }}
              sx={{ fontSize: '0.8rem', fontWeight: 600, color: '#64748b' }}
            >
              이메일 다시 입력하기
            </Button>
          </Box>
        </Box>
      )}
    </Box>
  );
};

export default FindPassword;
