import { CloseOutlined, DownOutlined, ReloadOutlined } from '@ant-design/icons';
import { useLocaleStore, useTabsStore } from '@eagle/core';
import { Button, Dropdown, type MenuProps } from 'antd';
import { useNavigate } from 'react-router';

export function TabBar() {
  const navigate = useNavigate();
  const t = useLocaleStore((s) => s.t);
  const tabs = useTabsStore((s) => s.tabs);
  const activePath = useTabsStore((s) => s.activePath);
  const closeTab = useTabsStore((s) => s.closeTab);
  const closeOtherTabs = useTabsStore((s) => s.closeOtherTabs);
  const closeAllClosableTabs = useTabsStore((s) => s.closeAllClosableTabs);
  const refreshTab = useTabsStore((s) => s.refreshTab);

  if (tabs.length === 0) {
    return null;
  }

  const handleClose = (path: string) => {
    const next = closeTab(path);
    if (next && next !== activePath) {
      void navigate(next);
    }
  };

  const actionItems: MenuProps['items'] = [
    {
      key: 'refresh',
      icon: <ReloadOutlined />,
      label: t('app.tabs.refresh'),
      onClick: () => refreshTab(activePath),
    },
    {
      key: 'closeOthers',
      label: t('app.tabs.closeOthers'),
      onClick: () => closeOtherTabs(activePath),
    },
    {
      key: 'closeAll',
      label: t('app.tabs.closeAll'),
      onClick: () => {
        const next = closeAllClosableTabs();
        if (next) {
          void navigate(next);
        }
      },
    },
  ];

  return (
    <div className="flex items-center justify-between gap-2 border-b border-eagle-border bg-eagle-panel px-4 py-1.5">
      <div className="flex flex-1 items-center gap-1.5 overflow-x-auto">
        {tabs.map((tab) => {
          const active = tab.path === activePath;
          return (
            <div
              key={tab.path}
              className={`group flex shrink-0 cursor-pointer items-center gap-2 rounded-md border px-3 py-1 text-xs transition-colors ${
                active
                  ? 'border-eagle-brand bg-eagle-brand/10 font-medium text-eagle-brand'
                  : 'border-eagle-border bg-transparent text-eagle-muted hover:text-inherit'
              }`}
            >
              <button
                type="button"
                className="cursor-pointer border-0 bg-transparent p-0 text-inherit"
                onClick={() => void navigate(tab.path)}
              >
                {t(tab.title, tab.title)}
              </button>
              {!tab.affix ? (
                <button
                  type="button"
                  aria-label={`关闭 ${t(tab.title, tab.title)}`}
                  className="cursor-pointer border-0 bg-transparent p-0 text-[10px] opacity-60 hover:opacity-100"
                  onClick={(e) => {
                    e.stopPropagation();
                    handleClose(tab.path);
                  }}
                >
                  <CloseOutlined />
                </button>
              ) : null}
            </div>
          );
        })}
      </div>

      <Dropdown menu={{ items: actionItems }} placement="bottomRight">
        <Button size="small" type="text" icon={<DownOutlined />} />
      </Dropdown>
    </div>
  );
}
