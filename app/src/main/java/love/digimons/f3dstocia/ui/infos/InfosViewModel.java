package love.digimons.f3dstocia.ui.infos;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

public class InfosViewModel extends ViewModel {
    private final MutableLiveData<String> mText = new MutableLiveData<>();

    public InfosViewModel() {
        mText.setValue("");
    }

    public LiveData<String> getText() {
        return mText;
    }
}
