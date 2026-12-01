/**
 * @file NotFoundPage.jsx
 * @description 앱에 없는 주소로 들어왔을 때의 안내 화면. 예전에는 말없이 첫 화면으로 옮겼는데,
 * 사용자가 무엇이 잘못됐는지 모른 채 다른 화면을 보게 되므로 '찾을 수 없는 페이지'를 알리고 갈 곳을 고르게 한다.
 * 메뉴·하단 탭은 레이아웃(MainLayout)이 그대로 그린다. 모양은 서버 공개 페이지의 오류 화면(PublicHtml.errorPage)·
 * nginx 404 화면(public/error/404.html)과 같다. 검색에 남지 않게 noindex를 붙인다.
 */
import { useEffect } from 'react';
import { Link as RouterLink, useLocation } from 'react-router-dom';
import Box from '@mui/material/Box';
import Button from '@mui/material/Button';
import Typography from '@mui/material/Typography';
import { resetDefaultSeo, setPageRobots, updatePageSeo } from '@/utils/seo.util';

// 다음에 갈 곳. 첫 두 개는 버튼, 나머지는 칩으로 보여 준다.
const LINKS = [
  { to: '/', label: '청약 캘린더로 가기' },
  { to: '/this-week', label: '이번 주 청약 보기' },
  { to: '/regions', label: '지역별 청약' },
  { to: '/match/zupzup', label: '무순위·줍줍 청약' },
  { to: '/match', label: '내게 맞는 청약' },
  { to: '/score', label: '청약 가점 계산기' },
  { to: '/faq', label: '청약 자주 묻는 질문' },
];

export default function NotFoundPage() {
  const { pathname } = useLocation();
  // 제목만 바꾸고 색인은 막는다. 떠나면 기본 제목·색인 지시로 되돌린다.
  useEffect(() => {
    updatePageSeo({
      title: '페이지를 찾을 수 없음 · TOADY',
      description: '주소가 바뀌었거나 없어진 페이지예요.',
      path: pathname,
    });
    const restoreRobots = setPageRobots('noindex, nofollow');
    return () => {
      restoreRobots();
      resetDefaultSeo();
    };
  }, [pathname]);

  const [primary, secondary, ...more] = LINKS;
  return (
    <Box component="section" sx={{ maxWidth: 760, mx: 'auto', px: { xs: 0, sm: 1 }, py: { xs: 1, sm: 2 } }}>
      <Box
        role="alert"
        sx={{
          bgcolor: '#fff',
          border: '1px solid #e2e8f0',
          borderRadius: '16px',
          px: { xs: 2.5, sm: 3 },
          py: { xs: 4, sm: 5 },
          textAlign: 'center',
          mb: 1.5,
        }}
      >
        <Typography
          aria-hidden="true"
          sx={{ fontSize: 44, fontWeight: 900, color: '#cbd5e1', letterSpacing: '0.04em', lineHeight: 1, mb: 0.5 }}
        >
          404
        </Typography>
        <Typography component="h1" sx={{ fontSize: '1.375rem', fontWeight: 800, color: '#0f172a', mb: 1 }}>
          찾을 수 없는 페이지예요
        </Typography>
        <Typography
          variant="body2"
          sx={{ color: '#64748b', maxWidth: 420, mx: 'auto', mb: 2.5, wordBreak: 'keep-all', lineHeight: 1.65 }}
        >
          주소가 바뀌었거나 없어진 페이지예요. 아래에서 청약 정보를 다시 찾아보세요.
        </Typography>
        <Box sx={{ display: 'flex', gap: 1, flexWrap: 'wrap', maxWidth: 460, mx: 'auto' }}>
          <Button
            component={RouterLink}
            to={primary.to}
            variant="contained"
            disableElevation
            sx={{ flex: '1 1 200px', minHeight: 48, borderRadius: '12px', fontWeight: 700 }}
          >
            {primary.label}
          </Button>
          <Button
            component={RouterLink}
            to={secondary.to}
            variant="outlined"
            sx={{ flex: '1 1 200px', minHeight: 48, borderRadius: '12px', fontWeight: 700 }}
          >
            {secondary.label}
          </Button>
        </Box>
      </Box>
      <Box
        component="nav"
        aria-label="다른 화면"
        sx={{ bgcolor: '#fff', border: '1px solid #e2e8f0', borderRadius: '16px', p: 2.5 }}
      >
        <Typography component="h2" sx={{ fontSize: '1rem', fontWeight: 700, mb: 1.25 }}>
          더 알아보기
        </Typography>
        <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 0.75 }}>
          {more.map(link => (
            <Box
              key={link.to}
              component={RouterLink}
              to={link.to}
              sx={{
                display: 'inline-flex',
                alignItems: 'center',
                minHeight: 40,
                px: 1.75,
                borderRadius: '999px',
                bgcolor: '#eef4ff',
                color: '#1d4ed8',
                fontSize: 13,
                fontWeight: 700,
                textDecoration: 'none',
                '&:hover': { bgcolor: '#dbe7fe' },
              }}
            >
              {link.label}
            </Box>
          ))}
        </Box>
      </Box>
    </Box>
  );
}
