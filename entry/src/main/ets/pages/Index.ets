import { common } from '@kit.AbilityKit'
import { resourceManager } from '@kit.LocalizationKit'

interface Game {
  start(manager: resourceManager.ResourceManager, dir: string): void
  status(): number
  suspend(paused: boolean): void
  nameRequest(): string | undefined
  nameResult(value: string): void
}

@Entry
@Component
struct Index {
  @State progress: string = '正在加载游戏资源…'
  @State editing: boolean = false
  @State value: string = ''
  private foreground: boolean = true
  private visibleSurface: boolean = true
  private game?: Game
  private poll: number = -1

  private begin(api: Game): void {
    const host = this.getUIContext().getHostContext()
    if (!host) {
      return
    }
    this.game = api
    api.start(host.resourceManager, host.filesDir)
    this.syncVisibility()
    clearInterval(this.poll)
    this.poll = setInterval(() => {
      const status = api.status()
      if (status < 0) {
        this.progress = status === -1 ? '未能读取资源包，请使用 deploy.ps1 重新部署。' : '游戏启动失败，请查看 StsHarmony 日志。'
        clearInterval(this.poll)
        return
      }
      if (status === 2) {
        clearInterval(this.poll)
        const ability = host as common.UIAbilityContext
        ability.terminateSelf().catch(() => { this.progress = '游戏已退出' })
        return
      }
      if (status === 1 && this.progress.length) {
        this.progress = ''
      }
      if (!this.editing) {
        const initial = api.nameRequest()
        if (initial !== undefined) {
          this.value = initial
          this.editing = true
          setTimeout(() => this.getUIContext().getFocusController().requestFocus('name'), 80)
        }
      }
    }, 150)
  }

  private commit(): void {
    if (this.editing) {
      this.game?.nameResult(this.value.trim())
      this.editing = false
    }
  }

  private syncVisibility(): void {
    this.game?.suspend(!this.foreground || !this.visibleSurface)
  }

  onPageShow(): void {
    this.foreground = true
    this.syncVisibility()
  }

  onPageHide(): void {
    this.foreground = false
    this.syncVisibility()
  }

  aboutToDisappear(): void {
    this.foreground = false
    this.syncVisibility()
    clearInterval(this.poll)
  }

  build() {
    Stack({alignContent: Alignment.Center}) {
      XComponent({ id: 'menu', type: XComponentType.SURFACE, libraryname: 'slaythespire' })
        .height('100%')
        .width('100%')
        .onVisibleAreaChange([0.0], (visible: boolean) => {
          this.visibleSurface = visible
          this.syncVisibility()
        })
        .onLoad((api?: object) => {
          if (api) {
            this.begin(api as Game)
          }
        })
      if (this.progress.length > 0) {
        Text(this.progress).fontColor('#DFD4B4').fontSize(15).backgroundColor(Color.Black)
      }
      if (this.editing) {
        Column() {
          Row({ space: 10 }) {
            TextInput({text: this.value, placeholder: '输入你的名字'})
              .id('name').width('45%').height(44).fontColor('#1A2730').backgroundColor('#F5F6F8').placeholderColor('#52646C').maxLength(16)
              .enterKeyType(EnterKeyType.Done)
              .onChange((s: string) => { this.value = s })
              .onSubmit(() => { this.commit() })
            Button('完成').height(44).enabled(this.value.trim().length > 0).onClick(() => { this.commit() })
            Button('取消').height(44).onClick(() => { this.value = ''; this.commit() })
          }.padding(12).backgroundColor('#EA22323B').borderRadius(16)
        }.padding({top: 12}).width('100%').height('100%')
         .backgroundColor('#40000000').onClick(() => {})
      }
    }.width('100%').height('100%')
     .backgroundColor(Color.Black)
  }
}
