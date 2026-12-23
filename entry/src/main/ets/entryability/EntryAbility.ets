import { UIAbility } from '@kit.AbilityKit'
import { window } from '@kit.ArkUI'
export default class EntryAbility extends UIAbility {
  async onWindowStageCreate(stage: window.WindowStage): Promise<void> {
    try {
      const main = stage.getMainWindowSync()
      await main.setWindowLayoutFullScreen(true)
      await main.setWindowSystemBarEnable([])
    } catch (err) {
      console.warn('Cannot change system bar mode', JSON.stringify(err))
    }
    try {
      await stage.loadContent('pages/Index')
    } catch(err) {
      console.error('Menu window creation failed', JSON.stringify(err))
    }
  }
}
