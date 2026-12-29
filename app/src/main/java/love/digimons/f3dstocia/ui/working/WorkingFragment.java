package love.digimons.f3dstocia.ui.working;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;

import love.digimons.f3dstocia.databinding.FragmentWorkingBinding;

public class WorkingFragment extends Fragment {

    public interface OnWorkingFragmentListener {
        void onSelectFileRequested(TextView resultView);
        void onWorkingViewDestroyed(TextView resultView);
    }

    private FragmentWorkingBinding binding;
    private OnWorkingFragmentListener listener;

    @Override
    public void onAttach(@NonNull Context context) {
        super.onAttach(context);
        if (context instanceof OnWorkingFragmentListener) {
            listener = (OnWorkingFragmentListener) context;
        } else {
            throw new IllegalStateException("La actividad debe implementar OnWorkingFragmentListener.");
        }
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             ViewGroup container, Bundle savedInstanceState) {
        binding = FragmentWorkingBinding.inflate(inflater, container, false);
        binding.buttonSelectFile.setOnClickListener(
                view -> listener.onSelectFileRequested(binding.textViewResult));
        return binding.getRoot();
    }

    @Override
    public void onDestroyView() {
        if (binding != null && listener != null) {
            listener.onWorkingViewDestroyed(binding.textViewResult);
        }
        super.onDestroyView();
        binding = null;
    }

    @Override
    public void onDetach() {
        super.onDetach();
        listener = null;
    }
}